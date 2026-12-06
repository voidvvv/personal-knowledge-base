package com.zhaokx.personalkb.category;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.llm.EmbeddingBatch;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import com.zhaokx.personalkb.llm.LlmException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 16.10 失败路径集成测试：embed 失败——创建不回滚（无向量行）、修改删除旧向量行。
 * 用 @Primary flaky 网关模拟向量化失败（与 EmbeddingFailureIntegrationTest 同一手法）。
 */
class CategoryEmbeddingFailureIntegrationTest extends AbstractIntegrationTest {

    static final AtomicReference<String> GATEWAY_MODE = new AtomicReference<>("OK");

    @TestConfiguration
    static class FlakyGatewayConfig {
        @Bean
        @Primary
        EmbeddingGateway flakyEmbeddingGateway() {
            return inputs -> {
                if ("FAIL".equals(GATEWAY_MODE.get())) {
                    throw new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, "模拟 429/500");
                }
                List<double[]> vectors = new ArrayList<>();
                for (int i = 0; i < inputs.size(); i++) {
                    double[] v = new double[1024];
                    v[0] = 0.25;
                    vectors.add(v);
                }
                return new EmbeddingBatch(vectors, "stub-embedding", 1024);
            };
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/v1/categories";

    private final AtomicInteger ipCounter = new AtomicInteger(40);

    @Autowired
    private JdbcClient jdbcClient;

    private RequestPostProcessor nextIp() {
        String ip = "10.31." + ipCounter.getAndIncrement() + ".7";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private JsonNode perform(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
            int expectedStatus) throws Exception {
        var result = mockMvc.perform(builder.with(nextIp()))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private JsonNode createCategory(String name, String description) throws Exception {
        var node = JSON.createObjectNode();
        node.put("name", name);
        node.put("description", description);
        return perform(builderWithJson(post(BASE), node.toString()), 201);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builderWithJson(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** 16.10：创建时 embed 失败——建库不回滚，但无向量行。 */
    @Test
    void create_embedFails_noRollback_noRow() throws Exception {
        GATEWAY_MODE.set("FAIL");
        try {
            var name = "embfail-" + UUID.randomUUID().toString().substring(0, 8);
            var created = createCategory(name, "创建时向量化失败");
            var id = UUID.fromString(created.get("data").get("id").asText());
            perform(get(BASE + "/" + id), 200);
            assertThat(rowCount(id)).isZero();
        } finally {
            GATEWAY_MODE.set("OK");
        }
    }

    private long rowCount(java.util.UUID id) {
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM kb_category_embedding WHERE category_id = :id")
                .param("id", id).query(Long.class).single();
        return count == null ? 0 : count;
    }

    /** 16.10：修改时 embed 失败——旧向量行被删除（不变式保持），库本身不回滚。 */
    @Test
    void update_embedFails_oldRowDeleted() throws Exception {
        GATEWAY_MODE.set("OK");
        var name = "embfail-" + UUID.randomUUID().toString().substring(0, 8);
        var created = createCategory(name, "正常描述");
        var id = UUID.fromString(created.get("data").get("id").asText());
        assertThat(rowCount(id)).isEqualTo(1);
        GATEWAY_MODE.set("FAIL");
        try {
            var node = JSON.createObjectNode();
            node.put("name", name);
            node.put("description", "新的描述");
            node.put("version", 0);
            perform(builderWithJson(put(BASE + "/" + id), node.toString()), 200);
            assertThat(rowCount(id)).isZero();
        } finally {
            GATEWAY_MODE.set("OK");
        }
    }
}
