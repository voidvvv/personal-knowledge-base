package com.zhaokx.personalkb.llm.mock;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatTurn;
import com.zhaokx.personalkb.llm.ChatUsage;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 假对话模型：回调顺序为多次 onDelta 后恰好一次 onComplete，内容回显最后一条用户消息。
 */
class MockChatGatewayTest {

    @Test
    void stream_replaysUserMessage_thenCompletes() {
        List<String> deltas = new ArrayList<>();
        List<ChatUsage> completions = new ArrayList<>();
        ChatRequest request = new ChatRequest(null, List.of(new ChatTurn(ChatTurn.Role.USER, "什么是向量检索？")));
        new MockChatGateway().stream(request, new ChatStreamListener() {
            @Override
            public void onDelta(String delta) {
                deltas.add(delta);
            }

            @Override
            public void onComplete(ChatUsage usage) {
                completions.add(usage);
            }

            @Override
            public void onError(com.zhaokx.personalkb.llm.LlmException error) {
                throw new AssertionError("mock 不应出错");
            }
        });
        assertThat(deltas).isNotEmpty();
        assertThat(completions).hasSize(1);
        assertThat(String.join("", deltas)).contains("什么是向量检索？");
    }

    @Test
    void stream_withoutUserTurn_usesPlaceholder() {
        List<String> deltas = new ArrayList<>();
        ChatRequest request = new ChatRequest(null, List.of());
        new MockChatGateway().stream(request, new ChatStreamListener() {
            @Override
            public void onDelta(String delta) {
                deltas.add(delta);
            }

            @Override
            public void onComplete(ChatUsage usage) {
            }

            @Override
            public void onError(com.zhaokx.personalkb.llm.LlmException error) {
            }
        });
        assertThat(String.join("", deltas)).isNotBlank();
    }
}
