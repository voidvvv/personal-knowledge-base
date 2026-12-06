package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.chat.application.ChatSessionCleanupTask;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 13.6 验收 11：保留天数设为 0 后，清理任务删除过期会话（消息与引用级联），
 * 未过期的会话不受影响。
 */
@org.springframework.boot.test.context.SpringBootTest(properties = "app.chat.session-retention-days=0")
class ChatSessionCleanupIntegrationTest extends ChatIntegrationBase {

    @Autowired
    private ChatSessionCleanupTask cleanupTask;

    @Autowired
    private org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Test
    void retentionZero_deletesExpiredSessions_only() throws Exception {
        // 过期会话：把 updated_at 拨回 1 小时前；未过期会话：拨到 1 小时后
        jdbc.sql("UPDATE chat_session SET updated_at = now() - interval '1 hour' WHERE id = CAST(:id AS uuid)")
                .param("id", sessionId).update();
        String freshSessionId = createSession(categoryId);
        jdbc.sql("UPDATE chat_session SET updated_at = now() + interval '1 hour' WHERE id = CAST(:id AS uuid)")
                .param("id", freshSessionId).update();
        // 给过期会话一条消息与一条引用，验证级联删除
        jdbc.sql("""
                INSERT INTO chat_message (id, session_id, role, content, status)
                VALUES (CAST(:id AS uuid), CAST(:sid AS uuid), 'USER', '旧问题', 'COMPLETE')
                """).param("id", UUID.randomUUID().toString()).param("sid", sessionId).update();

        int deleted = cleanupTask.runOnce();

        assertThat(deleted).isGreaterThanOrEqualTo(1);
        mockMvc.perform(get("/api/v1/chat/sessions/" + sessionId).with(nextIp()))
                .andExpect(status().isNotFound());
        MvcResult fresh = mockMvc.perform(get("/api/v1/chat/sessions/" + freshSessionId).with(nextIp()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(readJson(fresh.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
                "$.data.id")).isEqualTo(freshSessionId);
        Long leftoverMessages = jdbc.sql("SELECT COUNT(*) FROM chat_message WHERE session_id = CAST(:sid AS uuid)")
                .param("sid", sessionId).query(Long.class).single();
        assertThat(leftoverMessages).isZero();
    }

    /** F5：清理单轮事务最多删一个批次（1000），剩余留到下一轮。 */
    @Test
    void cleanupExpired_singleBatchPerRun_max1000PerRun() {
        String catId = categoryId;
        jdbc.sql("""
                INSERT INTO chat_session (id, title, updated_at)
                SELECT gen_random_uuid(), 'F5批量清理夹具', now() - interval '2 days'
                FROM generate_series(1, 1002)
                """).update();
        try {
            jdbc.sql("""
                    INSERT INTO chat_session_category (session_id, category_id)
                    SELECT s.id, CAST(:cat AS uuid)
                    FROM chat_session s WHERE s.title = 'F5批量清理夹具'
                    """).param("cat", java.util.UUID.fromString(catId)).update();
            assertThat(cleanupTask.runOnce()).isEqualTo(1000);
            int second = cleanupTask.runOnce();
            assertThat(second).isGreaterThanOrEqualTo(1);
            assertThat(second).isLessThan(1000);
            assertThat(cleanupTask.runOnce()).isZero();
        } finally {
            jdbc.sql("DELETE FROM chat_session_category WHERE category_id = CAST(:cat AS uuid)")
                    .param("cat", java.util.UUID.fromString(catId)).update();
            jdbc.sql("DELETE FROM chat_session WHERE title = 'F5批量清理夹具'").update();
        }
    }
}
