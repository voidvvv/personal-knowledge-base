package com.zhaokx.personalkb.llm.deepseek;

import com.zhaokx.personalkb.common.config.DeepSeekProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.ObjectMapper;

/**
 * llm.deepseek 真实适配器装配（mock profile 下不装配，改用 llm.mock）。
 * 看门狗调度器用于读取停顿检测（DEEPSEEK_TIMEOUT_SECONDS），单线程守护线程。
 */
@Configuration(proxyBeanMethods = false)
@Profile("!mock")
public class DeepSeekLlmConfiguration {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    public DeepSeekChatAdapter deepseekChatGateway(DeepSeekProperties properties, ObjectMapper objectMapper) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(
                namedDaemonThreadFactory("deepseek-watchdog"));
        return new DeepSeekChatAdapter(httpClient, properties, objectMapper,
                millis -> Thread.sleep(millis), watchdog);
    }

    static ThreadFactory namedDaemonThreadFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return task -> {
            Thread thread = new Thread(task, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
