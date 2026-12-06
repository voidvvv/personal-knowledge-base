package com.zhaokx.personalkb.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 16.8 保留期清理的集成验证：默认 30 天保留期下，只删过期行，保留未过期行。
 */
class McpLogCleanupIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private com.zhaokx.personalkb.mcp.application.McpLogRetentionCleanup cleanup;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void cleanupExpiredLogs_deletesOnlyExpiredRows() {
        jdbc.sql("INSERT INTO kb_mcp_call_log (id, token_label, tool_name, status, duration_ms, created_at)"
                + " VALUES (gen_random_uuid(), 'mcp-it-old', 'list_knowledge_bases', 'OK', 1,"
                + " now() - interval '40 days')").update();
        jdbc.sql("INSERT INTO kb_mcp_call_log (id, token_label, tool_name, status, duration_ms)"
                + " VALUES (gen_random_uuid(), 'mcp-it-new', 'list_knowledge_bases', 'OK', 1)").update();

        int deleted = cleanup.cleanupExpiredLogs();

        Long old = jdbc.sql("SELECT COUNT(*) FROM kb_mcp_call_log WHERE token_label = 'mcp-it-old'")
                .query(Long.class).single();
        Long fresh = jdbc.sql("SELECT COUNT(*) FROM kb_mcp_call_log WHERE token_label = 'mcp-it-new'")
                .query(Long.class).single();
        assertThat(deleted).isGreaterThanOrEqualTo(1);
        assertThat(old).isZero();
        assertThat(fresh).isEqualTo(1);
    }
}
