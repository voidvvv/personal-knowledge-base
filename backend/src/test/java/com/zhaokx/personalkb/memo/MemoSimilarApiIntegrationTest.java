package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 17.10 第 2 行 相似切片接口：默认带有效性条件（无效备忘不返回）；
 * includeInvalid=true 时返回并带备忘状态、生效/失效时间、被哪条取代。
 * 不套阈值、不做备忘限额、不做时间解析（不传范围参数）。
 */
class MemoSimilarApiIntegrationTest extends AbstractIntegrationTest {

    private static final AtomicInteger IP_COUNTER = new AtomicInteger(3000);

    @Autowired
    private JdbcClient jdbcClient;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.test.web.servlet.MockMvc mockMvc;

    @Test
    void similar_excludesInvalidByDefault_includesWithStatusWhenRequested() throws Exception {
        String categoryId = createCategory("相似切片-" + UUID.randomUUID().toString().substring(0, 8));
        String valid = createMemo("体检预约电话 13800000000", categoryId);
        String expired = createMemo("体检预约电话 13911111111", categoryId);
        awaitReady(valid);
        awaitReady(expired);
        jdbcClient.sql("UPDATE kb_memo SET valid_until = now() - interval '1 hour' WHERE document_id = ?::uuid")
                .param(expired).update();
        jdbcClient.sql("UPDATE kb_document SET published_memo_valid_until = now() - interval '1 hour'"
                + " WHERE id = ?::uuid").param(expired).update();
        String valid2 = createMemo("体检预约电话 13700000000", categoryId);
        awaitReady(valid2);
        String validChunk = chunkIdOf(valid);

        // 默认：无效（已过期）的备忘不返回，有效的照常返回
        var body = perform(get("/api/v1/chunks/" + validChunk + "/similar")
                .param("limit", "20"), 200);
        assertThat(fieldValues(body, "documentId")).contains(valid2).doesNotContain(expired);

        // includeInvalid=true：无效的返回，且带备忘状态与时间
        var withInvalid = perform(get("/api/v1/chunks/" + validChunk + "/similar")
                .param("limit", "20").param("includeInvalid", "true"), 200);

        assertThat(fieldValues(withInvalid, "documentId")).contains(valid2, expired);
        var expiredItem = firstItemWith(withInvalid, expired);
        assertThat(expiredItem.path("memoStatus").asString()).isEqualTo("EXPIRED");
        assertThat(expiredItem.path("memoValidUntil")).isNotNull();
        assertThat(expiredItem.path("memoSupersededBy").isNull()
                || expiredItem.path("memoSupersededBy").isMissingNode()).isTrue();
        // 有效的那条带 VALID
        var validItem = firstItemWith(withInvalid, valid2);
        assertThat(validItem.path("memoStatus").asString()).isEqualTo("VALID");
    }

    // ---------- helpers ----------

    private tools.jackson.databind.JsonNode perform(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
            int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(builder.with(ip()))
                .andExpect(status().is(expectedStatus)).andReturn();
        return tools.jackson.databind.json.JsonMapper.builder().build()
                .readTree(body(result));
    }

    private String createCategory(String name) throws Exception {
        var request = post("/api/v1/categories")
                .contentType("application/json")
                .content("{\"name\":\"" + name + "\",\"description\":\"相似切片测试库描述\"}");
        MvcResult result = mockMvc.perform(request.with(ip()))
                .andExpect(status().isCreated()).andReturn();
        return com.jayway.jsonpath.JsonPath.read(body(result), "$.data.id").toString();
    }

    private String createMemo(String content, String categoryId) throws Exception {
        var request = post("/api/v1/memos")
                .contentType("application/json")
                .content("{\"content\":\"" + content + "\",\"categoryId\":\"" + categoryId + "\"}");
        MvcResult result = mockMvc.perform(request.with(ip()))
                .andExpect(status().isCreated()).andReturn();
        return com.jayway.jsonpath.JsonPath.read(body(result), "$.data.id").toString();
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor ip() {
        int n = IP_COUNTER.getAndIncrement();
        return request -> {
            request.setRemoteAddr("10.13." + (n / 250 + 1) + "." + (n % 250 + 1));
            return request;
        };
    }

    private String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private String chunkIdOf(String memoId) {
        return jdbcClient.sql("SELECT id FROM kb_chunk WHERE document_id = ?::uuid")
                .param(memoId).query(String.class).single();
    }

    private void awaitReady(String memoId) throws Exception {
        Instant deadline = Instant.now().plusSeconds(10);
        while (!"READY".equals(statusOf(memoId))) {
            if (Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("memo not READY in 10s");
            }
            Thread.sleep(100);
        }
    }

    private String statusOf(String memoId) {
        return jdbcClient.sql("SELECT status FROM kb_document WHERE id = ?::uuid")
                .param(memoId).query(String.class).optional().orElse("MISSING");
    }

    private java.util.List<String> fieldValues(tools.jackson.databind.JsonNode body, String field) {
        java.util.List<String> values = new java.util.ArrayList<>();
        body.path("data").forEach(item -> values.add(item.path("chunk").path(field).asString()));
        return values;
    }

    private tools.jackson.databind.JsonNode firstItemWith(tools.jackson.databind.JsonNode body,
            String documentId) {
        for (var item : body.path("data")) {
            if (documentId.equals(item.path("chunk").path("documentId").asString())) {
                return item;
            }
        }
        throw new AssertionError("no item for document " + documentId);
    }
}
