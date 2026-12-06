package com.zhaokx.personalkb.category;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 16.10 集成测试：创建/修改后向量行写入或更新；删除级联；列表接口补"是否有描述"标记。
 * mock profile（MockEmbeddingGateway，向量确定性：同文本同向量）。
 */
class CategoryEmbeddingIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/v1/categories";
    /** V2 预置的"默认知识库"（描述为 NULL）。 */
    private static final String SEED_NAME = "默认知识库";

    private final AtomicInteger ipCounter = new AtomicInteger(30);

    @Autowired
    private JdbcClient jdbcClient;

    private RequestPostProcessor nextIp() {
        String ip = "10.30." + ipCounter.getAndIncrement() + ".7";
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

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder jsonBody(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private JsonNode createCategory(String name, String description) throws Exception {
        var node = JSON.createObjectNode();
        node.put("name", name);
        node.put("description", description);
        return perform(jsonBody(post(BASE), node.toString()), 201);
    }

    /** 16.10 V1 验收：新建后查表确认向量行写入。 */
    @Test
    void create_then_rowWritten() throws Exception {
        var name = "emb-" + UUID.randomUUID().toString().substring(0, 8);
        var created = createCategory(name, "创建即向量化");
        var id = UUID.fromString(created.get("data").get("id").asText());
        var row = jdbcClient.sql("""
                SELECT embedding_model, updated_at FROM kb_category_embedding WHERE category_id = :id
                """).param("id", id).query((rs, rowNum) -> rs.getString("embedding_model")).optional();
        assertThat(row).isPresent();
        assertThat(row.get()).isEqualTo("mock-embedding");
    }

    /** 16.10 V1 验收：修改描述后向量行跟着更新（向量文本变化）。 */
    @Test
    void update_then_rowUpdated() throws Exception {
        var name = "emb-" + UUID.randomUUID().toString().substring(0, 8);
        var created = createCategory(name, "修改前的描述");
        var id = UUID.fromString(created.get("data").get("id").asText());
        var before = vectorText(id);
        var node = JSON.createObjectNode();
        node.put("name", name);
        node.put("description", "修改后的描述");
        node.put("version", 0);
        perform(jsonBody(put(BASE + "/" + id), node.toString()), 200);
        var after = vectorText(id);
        assertThat(after).isPresent().isNotEqualTo(before);
    }

    private java.util.Optional<String> vectorText(java.util.UUID id) {
        return jdbcClient.sql("SELECT embedding::text FROM kb_category_embedding WHERE category_id = :id")
                .param("id", id).query(String.class).optional();
    }

    /** 16.10：删除知识库时向量行随库级联删除（外键 ON DELETE CASCADE）。 */
    @Test
    void delete_cascadesCategoryEmbeddingRow() throws Exception {
        var name = "emb-" + UUID.randomUUID().toString().substring(0, 8);
        var created = createCategory(name, "级联删除验证");
        var id = UUID.fromString(created.get("data").get("id").asText());
        assertThat(vectorText(id)).isPresent();
        perform(delete(BASE + "/" + id), 200);
        assertThat(vectorText(id)).isEmpty();
    }

    /** 16.10：列表接口补"是否有描述"标记（16.11 表）。种子"默认知识库"无描述 → false。 */
    @Test
    void list_flagFalseForSeedWithoutDescription() throws Exception {
        var body = perform(get(BASE).param("keyword", SEED_NAME), 200);
        var item = body.get("data").get("items").get(0);
        assertThat(item.get("name").asText()).isEqualTo(SEED_NAME);
        assertThat(item.get("description").isNull()).isTrue();
        assertThat(item.get("descriptionPresent").asBoolean()).isFalse();
    }

    /** 16.10：有描述的库 descriptionPresent=true（列表与详情同形状）。 */
    @Test
    void list_flagTrueWhenDescriptionPresent() throws Exception {
        var name = "emb-" + UUID.randomUUID().toString().substring(0, 8);
        createCategory(name, "有描述的库");
        var body = perform(get(BASE).param("keyword", name), 200);
        var item = body.get("data").get("items").get(0);
        assertThat(item.get("descriptionPresent").asBoolean()).isTrue();
    }
}
