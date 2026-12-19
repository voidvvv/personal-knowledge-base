package com.zhaokx.personalkb.chat.support;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatTurn;
import com.zhaokx.personalkb.llm.ChatUsage;
import com.zhaokx.personalkb.llm.LlmException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 可编排的对话网关：记录每次调用；默认回显最后一条用户消息（与 mock 行为一致）；
 * 可注入：改写调用抛错、改写返回指定文本、主回答前抛 LlmException、慢速流（可取消）。
 */
public final class ScriptedChatGateway implements ChatGateway {

    public final List<ChatRequest> calls = new CopyOnWriteArrayList<>();
    public final AtomicReference<LlmException> nextError = new AtomicReference<>();
    public final AtomicReference<String> rewriteAnswer = new AtomicReference<>();
    /** 17.6.6 时间解析调用返回的应答；null 时回显问题（默认，校验不过当作没有时间意图）。 */
    public final AtomicReference<String> timeParseAnswer = new AtomicReference<>();
    /** 主回答的固定应答；null 时回显问题（默认）。用于验证引用范围与零命中路径。 */
    public final AtomicReference<String> mainAnswer = new AtomicReference<>();
    public volatile boolean failRewriteCall;
    /** 非 null 时进入慢速模式：onStart+onDelta 后阻塞，直到句柄 cancel 释放（验收 5 用）。 */
    public volatile java.util.concurrent.CountDownLatch slowModeLatch;
    /** 慢速模式进入信号：onStart 之后、阻塞之前倒数，测试等它再模拟断开（消除竞态）。 */
    public final java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch> slowStarted =
            new java.util.concurrent.atomic.AtomicReference<>(new java.util.concurrent.CountDownLatch(1));

    @Override
    public void stream(ChatRequest request, ChatStreamListener listener) {
        calls.add(request);
        if (failRewriteCall && isRewriteCall(request)) {
            listener.onError(new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, "改写失败模拟"));
            return;
        }
        if (slowModeLatch != null) {
            listener.onStart(slowModeLatch::countDown);
            slowStarted.get().countDown();
            listener.onDelta("部分内容");
            try {
                slowModeLatch.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            listener.onError(new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, "用户已停止生成"));
            return;
        }
        LlmException error = nextError.getAndSet(null);
        if (error != null) {
            listener.onError(error);
            return;
        }
        String content = isTimeParseCall(request) && timeParseAnswer.get() != null
                ? timeParseAnswer.get()
                : isRewriteCall(request) && rewriteAnswer.get() != null
                        ? rewriteAnswer.get()
                        : mainAnswer.get() != null
                                ? mainAnswer.get()
                                : echoAnswer(request);
        listener.onDelta(content);
        if (extraDelta != null && !isRewriteCall(request) && !isTimeParseCall(request)) {
            listener.onDelta(extraDelta);
        }
        listener.onComplete(new ChatUsage(100, content.length(), "stop"));
    }

    public volatile String extraDelta;

    /** 改写调用 = 系统提示包含改写助手提示（8.3 查询改写）。 */
    public static boolean isRewriteCall(ChatRequest request) {
        String systemPrompt = request.systemPrompt();
        return systemPrompt != null && systemPrompt.contains("检索查询改写助手");
    }

    /** 17.6.6 时间解析调用 = 系统提示包含时间解析助手提示。 */
    public static boolean isTimeParseCall(ChatRequest request) {
        String systemPrompt = request.systemPrompt();
        return systemPrompt != null && systemPrompt.contains("时间解析助手");
    }

    private static String echoAnswer(ChatRequest request) {
        return request.turns().stream()
                .filter(turn -> turn.role() == ChatTurn.Role.USER)
                .reduce((first, second) -> second)
                .map(ChatTurn::content)
                .orElse("");
    }

}
