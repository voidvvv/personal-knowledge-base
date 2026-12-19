package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.chat.api.ChatMessageResponse;
import com.zhaokx.personalkb.chat.application.ChatMessageQueryService;
import com.zhaokx.personalkb.chat.application.ChatOrchestrationService;
import com.zhaokx.personalkb.chat.application.ChatSink;
import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.chat.support.ChatTestFixturesConfig;
import com.zhaokx.personalkb.chat.support.ScriptedChatGateway;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.llm.ChatUsage;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 13.6 验收 5：用户断开后服务端停止上游（句柄 cancel 被调用），
 * 已生成的部分保存为 ABORTED。断开语义由 sink 桩复现（与 SseChatSink 相同）。
 */
class ChatAbortedIntegrationTest extends ChatIntegrationBase {

    @Autowired
    private ChatOrchestrationService orchestration;
    @Autowired
    private ChatMessageQueryService messageQueryService;
    @Autowired
    private org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Test
    void clientDisconnect_stopsUpstream_savesAbortedWithin5s() throws Exception {
        // docs/05 §3 起零命中不再调用生成模型；这条用例验的是「调用中用户断开」，先种一份能命中的资料
        com.zhaokx.personalkb.chat.support.ChatTestFixtures.seedDocument(jdbc,
                UUID.fromString(categoryId), "入职指南",
                new String[][] {{com.zhaokx.personalkb.chat.support.ChatTestFixtures.KEYWORD_ONBOARDING,
                    "入职当天先到人事部报到。"}});
        ScriptedChatGateway gateway = ChatTestFixturesConfig.CHAT_GATEWAY;
        gateway.slowModeLatch = new CountDownLatch(1);
        DisconnectingSink sink = new DisconnectingSink();
        Thread worker = new Thread(() -> orchestration.sendMessage(
                UUID.fromString(sessionId), "入职流程是什么", "req-abort-test", sink));
        worker.start();
        assertThat(sink.sourcesSent.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(gateway.slowStarted.get().await(5, TimeUnit.SECONDS)).isTrue();
        sink.simulateDisconnect();
        assertThat(gateway.slowModeLatch.await(5, TimeUnit.SECONDS)).isTrue();
        worker.join(10_000);
        var page = messageQueryService.messagePage(UUID.fromString(sessionId), 1, 50);
        ChatMessageResponse last = page.items().getLast();
        assertThat(last.role()).isEqualTo("ASSISTANT");
        assertThat(last.status()).isEqualTo("ABORTED");
        assertThat(last.content()).isEqualTo("部分内容");
    }

    @Test
    void unbindingAfterFirstDeltaRejectsSecondAndErasesPartialAnswer() {
        com.zhaokx.personalkb.chat.support.ChatTestFixtures.seedDocument(jdbc,
                UUID.fromString(categoryId), "入职指南",
                new String[][] {{com.zhaokx.personalkb.chat.support.ChatTestFixtures.KEYWORD_ONBOARDING,
                    "入职当天先到人事部报到。"}}, true);
        var sink = new DisconnectingSink();
        var id = UUID.fromString(sessionId);
        sink.onFirstDelta = () -> jdbc.sql("DELETE FROM chat_session_category WHERE session_id = ?").param(id).update();
        chatGateway.mainAnswer.set("第一段");
        chatGateway.extraDelta = "不应发出";
        try {
            orchestration.sendMessage(id, "入职流程是什么", "req-revoke", sink);
        } finally {
            chatGateway.extraDelta = null;
        }
        assertThat(sink.deltas).containsExactly("第一段");
        assertThat(sink.failure).isEqualTo(ErrorCode.FILE_SOURCE_REVOKED);
        assertThat(jdbc.sql("SELECT content FROM chat_message WHERE session_id = ? AND role = 'ASSISTANT' AND status = 'ERROR'")
                .param(id).query(String.class).single()).isEmpty();
    }

    /** 断开的 sink 桩：sources 发出后模拟断开（isActive=false 并触发停止上游动作）。 */
    private static final class DisconnectingSink implements ChatSink {

        final CountDownLatch sourcesSent = new CountDownLatch(1);
        final AtomicBoolean disconnected = new AtomicBoolean(false);
        volatile Runnable abortAction;
        Runnable onFirstDelta;
        ErrorCode failure;
        final List<String> deltas = new java.util.ArrayList<>();

        @Override
        public void sendSources(List<RetrievedChunk> sources, com.zhaokx.personalkb.chat.application.ChatSink.TimeFilter timeFilter) {
            sourcesSent.countDown();
        }

        @Override
        public void sendDelta(String text, UUID messageId) {
            deltas.add(text);
            if (onFirstDelta != null && deltas.size() == 1) {
                onFirstDelta.run();
            }
        }

        @Override
        public void sendDone(UUID messageId, ChatUsage usage, String requestId) {
        }

        @Override
        public void sendError(ErrorCode code, String message, String requestId) {
            failure = code;
        }

        @Override
        public void complete() {
        }

        @Override
        public boolean isActive() {
            return !disconnected.get();
        }

        @Override
        public void onAbort(Runnable action) {
            this.abortAction = action;
        }

        void simulateDisconnect() {
            disconnected.set(true);
            Runnable action = abortAction;
            if (action != null) {
                action.run();
            }
        }
    }
}
