package com.zhaokx.personalkb.category;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 16.10 存量回填集成测试（任务手动 runOnce；启动自动跑已由测试属性调大到 1 小时）。
 * 覆盖：缺行补上、过期行刷新、新鲜行跳过、空描述不回填。
 */
class CategoryDescriptionEmbeddingBackfillIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final AtomicInteger ipCounter = new AtomicInteger(50);

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private com.zhaokx.personalkb.category.application.CategoryDescriptionEmbeddingTask task;

    private RequestPostProcessor nextIp() {
        String ip = "10.32." + ipCounter.getAndIncrement() + ".7";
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

    private java.util.UUID createOnly(String name, String description) throws Exception {
        var node = JSON.createObjectNode();
        node.put("name", name);
        node.put("description", description);
        var result = mockMvc.perform(post("/api/v1/categories")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(node.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        .with(nextIp()))
                .andExpect(status().isCreated()).andReturn();
        return UUID.fromString(JSON.readTree(
                result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .get("data").get("id").asText());
    }

    /** 回填条件 1：缺行补上。 */
    @Test
    void runOnce_missingRow_isBackfilled() throws Exception {
        var id = createOnly("backfill-" + UUID.randomUUID().toString().substring(0, 8), "缺行回填验证");
        jdbcClient.sql("DELETE FROM kb_category_embedding WHERE category_id = :id").param("id", id).update();
        assertThat(rowUpdatedAt(id)).isEmpty();
        int done = task.runOnce();
        assertThat(done).isGreaterThanOrEqualTo(1);
        assertThat(rowUpdatedAt(id)).isPresent();
    }

    /** 回填条件 2：过期行（行的 updated_at 早于 kb_category.updated_at）刷新。 */
    @Test
    void runOnce_staleRow_isRefreshed() throws Exception {
        var id = createOnly("backfill-" + UUID.randomUUID().toString().substring(0, 8), "过期回填验证");
        jdbcClient.sql("UPDATE kb_category SET updated_at = now() + interval '1 hour' WHERE id = :id")
                .param("id", id).update();
        var before = rowUpdatedAt(id);
        assertThat(before).isPresent();
        task.runOnce();
        var after = rowUpdatedAt(id);
        assertThat(after).isPresent();
        assertThat(after.get()).isAfter(before.get());
    }

    /** 新鲜行（行的 updated_at >= 库的 updated_at）不重复 embed。 */
    @Test
    void runOnce_freshRow_isSkipped() throws Exception {
        var id = createOnly("backfill-" + UUID.randomUUID().toString().substring(0, 8), "新鲜行验证");
        var before = rowUpdatedAt(id);
        assertThat(before).isPresent();
        task.runOnce();
        assertThat(rowUpdatedAt(id)).isEqualTo(before);
    }

    /** 描述为 NULL 的库不是回填目标（"无描述 → 无向量行"语义）。 */
    @Test
    void runOnce_nullDescription_notBackfilled() throws Exception {
        var id = createOnly("backfill-" + UUID.randomUUID().toString().substring(0, 8), "空描述验证");
        jdbcClient.sql("UPDATE kb_category SET description = NULL WHERE id = :id").param("id", id).update();
        jdbcClient.sql("DELETE FROM kb_category_embedding WHERE category_id = :id").param("id", id).update();
        task.runOnce();
        assertThat(rowUpdatedAt(id)).isEmpty();
    }

    private java.util.Optional<java.time.OffsetDateTime> rowUpdatedAt(java.util.UUID id) {
        return jdbcClient.sql("SELECT updated_at FROM kb_category_embedding WHERE category_id = :id")
                .param("id", id)
                .query(java.time.OffsetDateTime.class)
                .optional();
    }
}
