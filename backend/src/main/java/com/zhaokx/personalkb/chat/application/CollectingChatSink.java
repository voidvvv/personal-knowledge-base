package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.llm.ChatUsage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 非流式模式（8.5：?stream=false）：只收集结果不写流。
 * 编排结束后 controller 按收集到的数据组装 MessageResponse。
 */
public final class CollectingChatSink implements ChatSink {

    private volatile List<RetrievedChunk> sources = List.of();
    private volatile ChatSink.TimeFilter timeFilter;
    private final List<String> deltas = new ArrayList<>();
    private volatile UUID messageId;
    private volatile ChatUsage usage;
    private volatile ErrorCode errorCode;
    private volatile String errorMessage;

    @Override
    public void sendSources(List<RetrievedChunk> sources, ChatSink.TimeFilter timeFilter) {
        this.sources = List.copyOf(sources);
        this.timeFilter = timeFilter;
    }

    @Override
    public void sendDelta(String text, UUID messageId) {
        deltas.add(text);
        this.messageId = messageId;
    }

    @Override
    public void sendDone(UUID messageId, ChatUsage usage, String requestId) {
        this.messageId = messageId;
        this.usage = usage;
    }

    @Override
    public void sendError(ErrorCode code, String message, String requestId) {
        this.errorCode = code;
        this.errorMessage = message;
    }

    @Override
    public void complete() {
        // 非流式模式没有连接要关闭
    }

    @Override
    public boolean isActive() {
        return true;
    }

    @Override
    public void onAbort(Runnable action) {
        // 非流式模式没有可断开的连接
    }

    /** 编排结束后的读取接口。 */
    public List<RetrievedChunk> getSources() {
        return sources;
    }

    public ChatSink.TimeFilter getTimeFilter() {
        return timeFilter;
    }

    public UUID getMessageId() {
        return messageId;
    }

    public ChatUsage getUsage() {
        return usage;
    }

    public String getCombinedText() {
        return String.join("", deltas);
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }
}
