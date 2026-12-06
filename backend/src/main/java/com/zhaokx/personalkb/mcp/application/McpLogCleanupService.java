package com.zhaokx.personalkb.mcp.application;

import com.zhaokx.personalkb.common.config.McpProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 16.8 保留期清理：DELETE kb_mcp_call_log 中 created_at 早于保留期的行。
 * 失败由调用方（会话清理任务）兜住：清理失败不影响会话清理，也不影响工具调用。
 */
@Service
public class McpLogCleanupService implements McpLogRetentionCleanup {

    private final JdbcClient jdbcClient;
    private final McpProperties properties;

    public McpLogCleanupService(JdbcClient jdbcClient, McpProperties properties) {
        this.jdbcClient = jdbcClient;
        this.properties = properties;
    }

    @Override
    @Transactional
    public int cleanupExpiredLogs() {
        final int deleted = jdbcClient.sql(
                "DELETE FROM kb_mcp_call_log WHERE created_at < now() - make_interval(days => :days)")
                .param("days", properties.logRetentionDays())
                .update();
        return deleted;
    }
}
