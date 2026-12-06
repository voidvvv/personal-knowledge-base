package com.zhaokx.personalkb.mcp.application;

/**
 * 16.8：MCP 调用日志过期清理的用例接口。会话清理任务在每轮会话清理之后调用
 * （同一调度器）；实现方只删 kb_mcp_call_log 过期行，不碰其他表。
 */
public interface McpLogRetentionCleanup {

    /** 删除超过保留期的调用日志，返回删除行数。 */
    int cleanupExpiredLogs();
}
