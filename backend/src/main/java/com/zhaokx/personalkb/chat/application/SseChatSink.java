package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.llm.ChatUsage;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

/**
 * SSE 输出（7.7）：命名事件 + 单行 JSON；15 秒无事件发注释行 ": ping" 保活；
 * 用户断开（发送失败或连接回调）后停止发送、触发停止上游的动作。
 */
public final class SseChatSink implements ChatSink {

    /** 7.7：15 秒无事件时发保活注释行。 */
    static final long PING_INTERVAL_MILLIS = 15_000;
    /** SSE 事件名（7.7 固定顺序 sources → delta… → done|error）。 */
    static final String EVENT_SOURCES = "sources";
    static final String EVENT_DELTA = "delta";
    static final String EVENT_DONE = "done";
    static final String EVENT_ERROR = "error";

    private final SseEmitter emitter;
    private final ObjectMapper objectMapper;
    private final ScheduledExecutorService pingScheduler;
    private final ScheduledFuture<?> pingTask;
    private final Object sendLock = new Object();
    private final AtomicBoolean disconnected = new AtomicBoolean(false);
    private volatile Runnable abortAction;

    public SseChatSink(SseEmitter emitter, ObjectMapper objectMapper, ScheduledExecutorService pingScheduler) {
        this(emitter, objectMapper, pingScheduler, PING_INTERVAL_MILLIS);
    }

    /** 测试用：保活间隔可注入（F11），生产构造器固定 15 秒。 */
    SseChatSink(SseEmitter emitter, ObjectMapper objectMapper, ScheduledExecutorService pingScheduler,
            long pingIntervalMillis) {
        this.emitter = emitter;
        this.objectMapper = objectMapper;
        this.pingScheduler = pingScheduler;
        this.pingTask = pingScheduler.scheduleAtFixedRate(this::sendPing, pingIntervalMillis,
                pingIntervalMillis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void sendSources(List<RetrievedChunk> sources, ChatSink.TimeFilter timeFilter) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sources", sources.stream().map(SseChatSink::sourcePayload).toList());
        if (timeFilter != null) {
            Map<String, Object> tf = new LinkedHashMap<>();
            tf.put("type", timeFilter.type());
            tf.put("at", timeFilter.at());
            tf.put("from", timeFilter.from());
            tf.put("to", timeFilter.to());
            tf.put("field", timeFilter.field());
            tf.put("status", timeFilter.status());
            payload.put("timeFilter", tf);
        }
        send(EVENT_SOURCES, payload);
    }

    /**
     * 7.7 sources 事件项形状：rank/chunkId/documentId/documentTitle/chunkIndex/content/similarity
     * （F10：不带 headingPath）。16.11：categoryName；17.6.6：sourceType 与 recordedAt，
     * 老的前端读到多了字段不影响。
     */
    private static Map<String, Object> sourcePayload(RetrievedChunk chunk) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("rank", chunk.rank());
        item.put("chunkId", chunk.chunkId());
        item.put("documentId", chunk.documentId());
        item.put("documentTitle", chunk.documentTitle());
        item.put("categoryName", chunk.categoryName());
        item.put("chunkIndex", chunk.chunkIndex());
        item.put("content", chunk.content());
        item.put("similarity", chunk.similarity());
        item.put("sourceType", chunk.sourceType() == null ? null : chunk.sourceType().name());
        item.put("recordedAt", chunk.recordedAt());
        // docs/05 §8：事件时间与记录/有效时间分开；老数据为空表示未知。
        item.put("occurredAt", chunk.occurredAt());
        // docs/05 §2.4：同一套可见事实及证据字段随引用返回；没有事实时为空数组。
        item.put("facts", chunk.facts() == null ? List.of() : chunk.facts().stream()
                .map(SseChatSink::factPayload)
                .toList());
        return item;
    }

    private static Map<String, Object> factPayload(
            com.zhaokx.personalkb.document.domain.ContextFact fact) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("factId", fact.factId());
        payload.put("subjectKey", fact.subjectKey());
        payload.put("attributeKey", fact.attributeKey());
        payload.put("valueType", fact.valueType());
        payload.put("valueText", fact.valueText());
        payload.put("validFrom", fact.validFrom());
        payload.put("validUntil", fact.validUntil());
        payload.put("recordedAt", fact.recordedAt());
        payload.put("sourceRevision", fact.sourceRevision());
        payload.put("evidenceStart", fact.evidenceStart());
        payload.put("evidenceEnd", fact.evidenceEnd());
        payload.put("evidenceText", fact.evidenceText());
        return payload;
    }

    @Override
    public void sendDelta(String text, UUID messageId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("messageId", messageId);
        payload.put("text", text);
        send(EVENT_DELTA, payload);
    }

    @Override
    public void sendDone(UUID messageId, ChatUsage usage, String requestId) {
        String finishReason = usage == null || usage.finishReason() == null ? "stop" : usage.finishReason();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("messageId", messageId);
        payload.put("finishReason", finishReason);
        payload.put("truncated", "length".equals(finishReason));
        Map<String, Object> usageJson = new LinkedHashMap<>();
        usageJson.put("promptTokens", usage == null ? null : usage.promptTokens());
        usageJson.put("completionTokens", usage == null ? null : usage.completionTokens());
        payload.put("usage", usageJson);
        payload.put("requestId", requestId);
        send(EVENT_DONE, payload);
    }

    @Override
    public void sendError(ErrorCode code, String message, String requestId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("code", code.name());
        payload.put("message", message);
        payload.put("requestId", requestId);
        send(EVENT_ERROR, payload);
    }

    @Override
    public void complete() {
        pingTask.cancel(false);
        try {
            emitter.complete();
        } catch (Exception ex) {
            // 连接已断开时 complete 抛错：断开路径已处理，无需再发任何事件
        }
    }

    @Override
    public boolean isActive() {
        return !disconnected.get();
    }

    @Override
    public void onAbort(Runnable action) {
        if (disconnected.get()) {
            action.run();
        } else {
            this.abortAction = action;
        }
    }

    private void send(String eventName, Object payload) {
        synchronized (sendLock) {
            if (disconnected.get()) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().name(eventName).data(toJson(payload)));
            } catch (IOException | IllegalStateException ex) {
                handleDisconnect();
            }
        }
    }

    /** 7.7 保活：15 秒无事件时发一条注释行；前端忽略注释行。 */
    private void sendPing() {
        synchronized (sendLock) {
            if (disconnected.get()) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (IOException | IllegalStateException ex) {
                handleDisconnect();
            }
        }
    }

    private String toJson(Object payload) {
        return objectMapper.writeValueAsString(payload);
    }

    /** 用户断开：停止保活、标记断开、执行停止上游的动作（幂等）。 */
    private void handleDisconnect() {
        if (disconnected.compareAndSet(false, true)) {
            pingTask.cancel(false);
            Runnable action = abortAction;
            if (action != null) {
                action.run();
            }
        }
    }
}
