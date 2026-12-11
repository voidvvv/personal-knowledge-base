package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatStreamHandle;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatTurn;
import com.zhaokx.personalkb.llm.ChatUsage;
import com.zhaokx.personalkb.llm.LlmException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** 17.8.3 单次模型调用的收集、错误与超时（用可编排的假网关，不连模型）。 */
class MemoOrganizeModelClientTest {

    private static final ChatRequest REQUEST = new ChatRequest("system",
            List.of(new ChatTurn(ChatTurn.Role.USER, "memo")));

    @Test
    void collectsDeltasIntoOneText() {
        ChatGateway gateway = (request, listener) -> {
            listener.onDelta("{\"kind\":");
            listener.onDelta("\"FACT\"}");
            listener.onComplete(new ChatUsage(1, 2, "stop"));
        };
        MemoOrganizeModelClient client = new MemoOrganizeModelClient(gateway);
        try {
            assertThat(client.complete(REQUEST, 5)).isEqualTo("{\"kind\":\"FACT\"}");
        } finally {
            client.shutdown();
        }
    }

    @Test
    void listenerErrorPropagates() {
        ChatGateway gateway = (request, listener) ->
                listener.onError(new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, "上游失败"));
        MemoOrganizeModelClient client = new MemoOrganizeModelClient(gateway);
        try {
            assertThatThrownBy(() -> client.complete(REQUEST, 5))
                    .isInstanceOf(LlmException.class)
                    .hasMessageContaining("上游失败");
        } finally {
            client.shutdown();
        }
    }

    @Test
    void timeoutCancelsUpstreamAndThrows() throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        CountDownLatch cancelledLatch = new CountDownLatch(1);
        ChatGateway gateway = (request, listener) -> {
            ChatStreamHandle handle = () -> {
                cancelled.set(true);
                cancelledLatch.countDown();
            };
            listener.onStart(handle);
            try {
                cancelledLatch.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        };
        MemoOrganizeModelClient client = new MemoOrganizeModelClient(gateway);
        try {
            assertThatThrownBy(() -> client.complete(REQUEST, 1))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("超时");
            assertThat(cancelled).isTrue();
        } finally {
            client.shutdown();
        }
    }
}
