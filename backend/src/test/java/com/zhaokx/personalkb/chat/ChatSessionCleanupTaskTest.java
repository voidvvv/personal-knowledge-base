package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.chat.application.ChatSessionCleanupTask;
import com.zhaokx.personalkb.chat.application.ChatSessionService;
import com.zhaokx.personalkb.common.config.ChatProperties;
import com.zhaokx.personalkb.mcp.application.McpLogRetentionCleanup;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 16.8：MCP 日志清理挂在会话清理之后（同一轮次先会话后日志），
 * 且日志清理失败不影响会话清理（返回值保持正常）。
 */
class ChatSessionCleanupTaskTest {

    @Test
    void mcpLogCleanupRunsAfterSessionCleanup_inSameRound() {
        List<String> order = new ArrayList<>();
        ChatSessionService sessions = mock(ChatSessionService.class);
        when(sessions.cleanupExpired(anyInt())).thenAnswer(inv -> {
            order.add("sessions");
            return 3;
        });
        McpLogRetentionCleanup mcpLogs = mock(McpLogRetentionCleanup.class);
        doAnswer(inv -> {
            order.add("mcp-logs");
            return 5;
        }).when(mcpLogs).cleanupExpiredLogs();
        ChatSessionCleanupTask task = new ChatSessionCleanupTask(sessions, chatProps(), mcpLogs);

        int deleted = task.runOnce();

        assertThat(deleted).isEqualTo(3);
        assertThat(order).containsExactly("sessions", "mcp-logs");
        verify(mcpLogs).cleanupExpiredLogs();
    }

    @Test
    void mcpLogCleanupFailure_doesNotAffectSessionCleanup() {
        ChatSessionService sessions = mock(ChatSessionService.class);
        when(sessions.cleanupExpired(anyInt())).thenReturn(2);
        McpLogRetentionCleanup mcpLogs = mock(McpLogRetentionCleanup.class);
        doThrow(new IllegalStateException("db down")).when(mcpLogs).cleanupExpiredLogs();
        ChatSessionCleanupTask second = new ChatSessionCleanupTask(sessions, chatProps(), mcpLogs);
        int deleted = second.runOnce();
        assertThat(deleted).isEqualTo(2);
    }

    private static ChatProperties chatProps() {
        return new ChatProperties(6, 4000, 30);
    }
}
