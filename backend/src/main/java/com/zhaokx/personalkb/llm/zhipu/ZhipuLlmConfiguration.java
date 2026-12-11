package com.zhaokx.personalkb.llm.zhipu;

import com.zhaokx.personalkb.common.config.MemoVisionProperties;
import com.zhaokx.personalkb.common.config.ZhipuProperties;
import com.zhaokx.personalkb.llm.VisionGateway;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * llm.zhipu 真实适配器装配（mock profile 下不装配，改用 llm.mock）。
 * RestClient 的读取超时来自 EMBEDDING_TIMEOUT_SECONDS。
 */
@Configuration(proxyBeanMethods = false)
@Profile("!mock")
public class ZhipuLlmConfiguration {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    public ZhipuEmbeddingAdapter zhipuEmbeddingAdapter(ZhipuProperties properties, ObjectMapper objectMapper) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(properties.timeoutSeconds()));
        RestClient restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("Authorization", "Bearer " + properties.apiKey())
                .defaultHeader("Content-Type", "application/json")
                .build();
        return new ZhipuEmbeddingAdapter(restClient, properties, objectMapper, millis -> Thread.sleep(millis));
    }

    /**
     * 17.9.4 视觉模型（D35 默认 glm-4.1v-thinking-flash）：与向量模型共用智谱密钥与
     * base-url，单独按 MEMO_VISION_TIMEOUT_SECONDS 设读超时；上层还有一层 Future 看门狗。
     */
    @Bean
    public VisionGateway zhipuVisionAdapter(ZhipuProperties properties,
            MemoVisionProperties visionProperties, ObjectMapper objectMapper) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(visionProperties.timeoutSeconds()));
        RestClient restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("Authorization", "Bearer " + properties.apiKey())
                .defaultHeader("Content-Type", "application/json")
                .build();
        return new ZhipuVisionAdapter(restClient, visionProperties, objectMapper);
    }
}
