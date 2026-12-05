package com.zhaokx.personalkb.chat;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * chat 模块的 Bean 装配：流式编排执行器（虚拟线程）与 SSE 保活调度器。
 */
@Configuration(proxyBeanMethods = false)
public class ChatModuleConfiguration {

    @Bean(destroyMethod = "close")
    public ExecutorService chatStreamExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    @Bean(destroyMethod = "shutdownNow")
    public ScheduledExecutorService chatPingScheduler() {
        return Executors.newSingleThreadScheduledExecutor(daemonThreads("chat-ping"));
    }

    public static ThreadFactory daemonThreads(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return task -> {
            Thread thread = new Thread(task, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
