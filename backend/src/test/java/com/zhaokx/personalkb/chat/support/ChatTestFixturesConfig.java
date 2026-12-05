package com.zhaokx.personalkb.chat.support;

import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * chat 集成测试的受控 Bean：受控向量网关 + 可编排对话网关（@Primary 覆盖 mock 实现）。
 * 静态持有对话网关引用，测试基类每次用例前重置状态。
 */
@TestConfiguration(proxyBeanMethods = false)
public class ChatTestFixturesConfig {

    public static final ScriptedChatGateway CHAT_GATEWAY = new ScriptedChatGateway();

    @Bean
    @Primary
    public EmbeddingGateway controlledEmbeddingGateway() {
        return ChatTestFixtures.keywordEmbeddingGateway();
    }

    @Bean
    @Primary
    public ChatGateway scriptedChatGateway() {
        return CHAT_GATEWAY;
    }
}
