package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * MCP 配置（16.8 保留期）。日志保留天数 KB_MCP_LOG_RETENTION_DAYS 默认 30，
 * 由会话清理任务在同一调度器里顺带清理 kb_mcp_call_log。
 */
@ConfigurationProperties(prefix = "app.mcp")
public record McpProperties(int logRetentionDays) {

    public McpProperties {
        if (logRetentionDays < 0) {
            throw new IllegalArgumentException("KB_MCP_LOG_RETENTION_DAYS 不能为负");
        }
    }
}
