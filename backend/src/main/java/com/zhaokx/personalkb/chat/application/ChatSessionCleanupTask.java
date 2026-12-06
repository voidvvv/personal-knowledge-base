package com.zhaokx.personalkb.chat.application;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.stereotype.Component;
import com.zhaokx.personalkb.chat.ChatModuleConfiguration;

/**
 * 8.6 会话保留期清理任务：应用启动 1 分钟后执行一次，之后每天 03:30（服务器
 * 本地时间）执行。单线程守护调度器；日志记录本轮删除的会话数。
 * 16.8：每轮会话清理之后顺带清理 MCP 调用日志（同一调度器、同一轮次），
 * 日志清理失败只记 warning，不影响会话清理结果。
 */
@Component
public class ChatSessionCleanupTask implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ChatSessionCleanupTask.class);
    static final Duration INITIAL_DELAY = Duration.ofMinutes(1);
    static final LocalTime DAILY_RUN_TIME = LocalTime.of(3, 30);
    private static final long DAY_MILLIS = 24L * 60 * 60 * 1000;

    private final ChatSessionService sessionService;
    private final com.zhaokx.personalkb.common.config.ChatProperties chatProperties;
    private final com.zhaokx.personalkb.mcp.application.McpLogRetentionCleanup mcpLogCleanup;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            ChatModuleConfiguration.daemonThreads("chat-cleanup"));
    private volatile boolean started;

    public ChatSessionCleanupTask(ChatSessionService sessionService,
            com.zhaokx.personalkb.common.config.ChatProperties chatProperties,
            com.zhaokx.personalkb.mcp.application.McpLogRetentionCleanup mcpLogCleanup) {
        this.sessionService = sessionService;
        this.chatProperties = chatProperties;
        this.mcpLogCleanup = mcpLogCleanup;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (started) {
            return;
        }
        started = true;
        scheduler.execute(this::runOnce);
        scheduler.scheduleAtFixedRate(this::runOnce,
                initialDelayToNextDailyRun(), DAY_MILLIS, TimeUnit.MILLISECONDS);
        log.info("会话清理任务已排程：启动后 {} 分钟首跑，之后每天 {} 执行",
                INITIAL_DELAY.toMinutes(), DAILY_RUN_TIME);
    }

    /** 手动触发一轮清理（集成测试用），返回删除的会话数。 */
    public int runOnce() {
        int deleted = sessionService.cleanupExpired(chatProperties.sessionRetentionDays());
        if (deleted > 0) {
            log.info("会话清理完成：删除 {} 个过期会话", deleted);
        }
        cleanupMcpLogsIsolated();
        return deleted;
    }

    /**
     * 16.8：会话清理之后顺带清理 MCP 调用日志；日志清理失败只记 warning，
     * 不改变会话清理的结果与返回值。
     */
    private void cleanupMcpLogsIsolated() {
        try {
            int deletedLogs = mcpLogCleanup.cleanupExpiredLogs();
            if (deletedLogs > 0) {
                log.info("MCP 调用日志清理完成：删除 {} 条过期日志", deletedLogs);
            }
        } catch (RuntimeException ex) {
            log.warn("MCP 调用日志清理失败（不影响会话清理）: {}", ex.getMessage());
        }
    }

    /** 距下一个本地 03:30 的毫秒数。 */
    static long initialDelayToNextDailyRun() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime nextRun = now.toLocalDate().atTime(DAILY_RUN_TIME);
        if (!nextRun.isAfter(now)) {
            nextRun = nextRun.plusDays(1);
        }
        return Duration.between(now, nextRun).toMillis();
    }

    @Override
    public void destroy() {
        scheduler.shutdownNow();
    }
}
