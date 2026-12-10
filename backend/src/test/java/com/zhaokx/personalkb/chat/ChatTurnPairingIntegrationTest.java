package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * docs/05 §2.6：聊天轮次按显式关联配对——同一会话里两条问答乱序完成（助手消息的
 * created_at 与所属用户消息不连续）时，仍然配成正确的两组，不按相邻行硬配。
 * 历史行没有关联时回退到旧的相邻配对规则。
 */
class ChatTurnPairingIntegrationTest extends ChatIntegrationBase {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void outOfOrderCompletions_pairByReplyToMessageId() throws Exception {
        UUID q1 = UUID.randomUUID();
        UUID q2 = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        Instant now = Instant.now();
        // 完成顺序：先回答第二问（a2），后回答第一问（a1）——相邻配配对会把 A2 配给 Q1
        insertMessage(q1, "USER", "COMPLETE", "第一问的内容", now.minusSeconds(400), null);
        insertMessage(q2, "USER", "COMPLETE", "第二问的内容", now.minusSeconds(300), null);
        insertMessage(a2, "ASSISTANT", "COMPLETE", "第二问的回答", now.minusSeconds(200), q2);
        insertMessage(a1, "ASSISTANT", "COMPLETE", "第一问的回答", now.minusSeconds(100), q1);

        ask("第三问");

        var turns = chatGateway.calls.getLast().turns();
        // 正确配对后按用户消息时间排序：Q1→A1、Q2→A2，最后是当前问题（带参考资料包装）
        assertThat(turns).hasSize(5);
        assertThat(turns.subList(0, 4)).extracting(turn -> turn.content()).containsExactly(
                "第一问的内容", "第一问的回答", "第二问的内容", "第二问的回答");
        assertThat(turns.get(4).content()).contains("第三问");
    }

    @Test
    void legacyRowsWithoutReplyTo_fallBackToAdjacentPairing() throws Exception {
        // 模拟本迁移之前的历史行：assistant 没有 reply_to_message_id
        insertMessage(UUID.randomUUID(), "USER", "COMPLETE", "历史问题", Instant.now().minusSeconds(300), null);
        insertMessage(UUID.randomUUID(), "ASSISTANT", "COMPLETE", "历史回答", Instant.now().minusSeconds(200), null);

        ask("新问题");

        assertThat(chatGateway.calls.getLast().turns()).hasSize(3);
        assertThat(chatGateway.calls.getLast().turns().subList(0, 2))
                .extracting(turn -> turn.content())
                .containsExactly("历史问题", "历史回答");
        assertThat(chatGateway.calls.getLast().turns().get(2).content()).contains("新问题");
    }

    private void insertMessage(UUID id, String role, String messageStatus, String content, Instant createdAt,
            UUID replyTo) {
        jdbc.sql("""
                INSERT INTO chat_message (id, session_id, role, content, status, created_at, reply_to_message_id)
                VALUES (:id, :sessionId, :role, :content, :status, :createdAt, :replyTo)
                """)
                .param("id", id)
                .param("sessionId", UUID.fromString(sessionId))
                .param("role", role)
                .param("content", content)
                .param("status", messageStatus)
                .param("createdAt", java.sql.Timestamp.from(createdAt))
                .param("replyTo", replyTo)
                .update();
    }

    private void ask(String question) throws Exception {
        mockMvc.perform(post("/api/v1/chat/sessions/" + sessionId + "/messages").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .param("stream", "false")
                        .content("{\"question\":\"" + question + "\"}"))
                .andExpect(status().isOk());
    }
}
