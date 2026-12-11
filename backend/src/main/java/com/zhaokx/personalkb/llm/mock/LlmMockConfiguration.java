package com.zhaokx.personalkb.llm.mock;

import com.zhaokx.personalkb.common.config.ZhipuProperties;
import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import com.zhaokx.personalkb.llm.VisionGateway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * mock profile：用两个确定性假实现替代真实模型，不需要任何密钥。
 * 只用于本地联调与测试；部署脚本不允许激活这个 profile（10.5）。
 */
@Configuration(proxyBeanMethods = false)
@Profile("mock")
public class LlmMockConfiguration {

    @Bean
    public EmbeddingGateway mockEmbeddingGateway(ZhipuProperties zhipu) {
        return new MockEmbeddingGateway(zhipu.embeddingDimensions());
    }

    @Bean
    public ChatGateway mockChatGateway() {
        return new MockChatGateway();
    }

    /** 里程碑六图片识别的假视觉模型：mock profile 不需要密钥，队列可以跑完整流程。 */
    @Bean
    public VisionGateway mockVisionGateway() {
        return new MockVisionGateway();
    }
}
