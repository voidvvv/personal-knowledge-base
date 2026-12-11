package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatStreamHandle;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatUsage;
import com.zhaokx.personalkb.llm.LlmException;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/**
 * 17.8.3 整理建议的单次模型调用：非流式收集文本，单独执行并受
 * MEMO_ORGANIZE_TIMEOUT_SECONDS 限制；超时关闭上游流并放弃这一次调用。
 * 重试一次的策略在 MemoOrganizeService（重试调用与输出解析）。
 */
@Component
public class MemoOrganizeModelClient {

    private static final int TIMEOUT_MESSAGE_LIMIT = 200;

    private final ChatGateway chatGateway;
    private final ExecutorService callExecutor = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("memo-organize-call-", 0).factory());

    public MemoOrganizeModelClient(ChatGateway chatGateway) {
        this.chatGateway = chatGateway;
    }

    /** 收集整段输出；调用失败/超时抛运行时异常，由调用方按失败处理。 */
    public String complete(ChatRequest request, int timeoutSeconds) {
        AtomicReference<ChatStreamHandle> handleRef = new AtomicReference<>();
        StringBuilder collected = new StringBuilder();
        Future<String> future = callExecutor.submit(() -> {
            chatGateway.stream(request, new ChatStreamListener() {
                @Override
                public void onStart(ChatStreamHandle handle) {
                    handleRef.set(handle);
                }

                @Override
                public void onDelta(String delta) {
                    collected.append(delta);
                }

                @Override
                public void onComplete(ChatUsage usage) {
                    // 整理只关心文本，不关心用量
                }

                @Override
                public void onError(LlmException error) {
                    throw error;
                }
            });
            return collected.toString();
        });
        try {
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException ex) {
            ChatStreamHandle handle = handleRef.get();
            if (handle != null) {
                handle.cancel();
            }
            future.cancel(true);
            throw new IllegalStateException(
                    "整理建议模型调用超时（" + timeoutSeconds + " 秒）", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("整理建议模型调用被中断", ex);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("整理建议模型调用失败", cause);
        }
    }

    @PreDestroy
    void shutdown() {
        callExecutor.shutdownNow();
    }

    /** 仅用于日志：异常信息不落上游原始响应，也不含密钥。 */
    static String describe(Throwable error) {
        String message = error == null ? null : error.getMessage();
        if (message == null) {
            return error == null ? "unknown" : error.getClass().getSimpleName();
        }
        return message.length() <= TIMEOUT_MESSAGE_LIMIT ? message : message.substring(0, TIMEOUT_MESSAGE_LIMIT);
    }
}
