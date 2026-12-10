package com.zhaokx.personalkb.chat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.chat.support.ChatTestFixturesConfig;
import com.zhaokx.personalkb.chat.support.ScriptedChatGateway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.web.servlet.MvcResult;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.UUID;

/**
 * chat 集成测试公共基类：Testcontainers + mock profile + 受控向量网关与可编排对话网关。
 * 每个请求带独立来源 IP（限流按 IP 分桶），避免共享限流桶互相污染。
 */
@org.springframework.context.annotation.Import(ChatTestFixturesConfig.class)
public abstract class ChatIntegrationBase extends AbstractIntegrationTest {

    protected ScriptedChatGateway chatGateway;
    protected String sessionId;
    protected String categoryId;

    @BeforeEach
    void setUpChatFixtures() {
        chatGateway = ChatTestFixturesConfig.CHAT_GATEWAY;
        chatGateway.calls.clear();
        chatGateway.nextError.set(null);
        chatGateway.rewriteAnswer.set(null);
        chatGateway.timeParseAnswer.set(null);
        chatGateway.mainAnswer.set(null);
        chatGateway.failRewriteCall = false;
        chatGateway.slowModeLatch = null;
        chatGateway.slowStarted.set(new java.util.concurrent.CountDownLatch(1));
        categoryId = createCategory("M4测试库-" + UUID.randomUUID().toString().substring(0, 8));
        sessionId = createSession(categoryId);
    }

    /** 每个请求一个独立 IP：MockMvc 的 remoteAddr 独立于真实请求线程。 */
    private static final AtomicInteger IP_COUNTER = new AtomicInteger();

    protected static org.springframework.test.web.servlet.request.RequestPostProcessor nextIp() {
        int n = IP_COUNTER.incrementAndGet();
        return req -> {
            req.setRemoteAddr("10.100." + (n / 250 + 1) + "." + (n % 250 + 1));
            return req;
        };
    }

    protected String createCategory(String name) {
        try {
            MvcResult result = mockMvc.perform(post("/api/v1/categories").with(nextIp())
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"" + name + "\", \"description\":\"对话测试描述\"}"))
                    .andExpect(status().isCreated())
                    .andReturn();
            return readJson(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8), "$.data.id");
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    protected String createSession(String... catIds) {
        StringBuilder ids = new StringBuilder("[");
        for (int i = 0; i < catIds.length; i++) {
            if (i > 0) {
                ids.append(',');
            }
            ids.append('"').append(catIds[i]).append('"');
        }
        String payload = "{\"categoryIds\":" + ids.append("]}").toString();
        try {
            MvcResult result = mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isCreated())
                    .andReturn();
            return readJson(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8), "$.data.id");
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    protected static String readJson(String json, String path) {
        return com.jayway.jsonpath.JsonPath.read(json, path).toString();
    }
}
