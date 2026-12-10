package com.zhaokx.personalkb.category;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
 * 17.10 第 8/9 行（D33）统计口径：知识库列表的文档数/完成数不含备忘、另加备忘数，
 * 切片数含备忘切片；删除前的用量统计同时给出文档数与备忘数（文案“多少个文档、多少条备忘”）。
 */
class CategoryMemoStatsIntegrationTest extends AbstractIntegrationTest {

    private static final AtomicInteger IP_COUNTER = new AtomicInteger(4000);

    @Autowired
    private JdbcClient jdbcClient;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.test.web.servlet.MockMvc mockMvc;

    @Test
    void categoryStats_excludeMemosFromDocumentCounts_addMemoCount() throws Exception {
        String categoryId = createCategory("统计-含备忘");
        seedReadyWebDocument(UUID.fromString(categoryId));
        String memoId = createMemo("体检预约电话 13800000000", categoryId);
        awaitReady(memoId);

        var categories = perform(get("/api/v1/categories").param("keyword", "统计-含备忘-"), 200)
                .path("data").path("items");
        var target = streamOf(categories)
                .filter(c -> categoryId.equals(c.path("id").asString()))
                .findFirst().orElseThrow();

        // 文档数、完成数不含备忘；备忘数单列；切片数含备忘切片
        assertThat(target.path("documentCount").asLong()).isEqualTo(1);
        assertThat(target.path("readyDocumentCount").asLong()).isEqualTo(1);
        assertThat(target.path("memoCount").asLong()).isEqualTo(1);
        assertThat(target.path("chunkCount").asLong()).isEqualTo(2);
    }

    @Test
    void deleteUsage_messageCountsDocumentsAndMemos() throws Exception {
        String categoryId = createCategory("统计-删除文案");
        seedReadyWebDocument(UUID.fromString(categoryId));
        String memoId = createMemo("体检预约电话 13800000000", categoryId);
        awaitReady(memoId);

        var error = perform(delete("/api/v1/categories/" + categoryId), 409);
        assertThat(error.path("message").asString())
                .contains("1 个文档").contains("1 条备忘");
    }

    // ---------- helpers ----------

    /** 直插一个 READY 的 WEB 文档与一个切片（等价于 chat 包夹具，但避免跨模块依赖）。 */
    private void seedReadyWebDocument(UUID categoryId) {
        UUID documentId = UUID.randomUUID();
        UUID chunkId = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status, chunk_count, source_url)
                VALUES (:id, :categoryId, 'WEB', '体检手册', 'READY', 1, :sourceUrl)
                """).param("id", documentId).param("categoryId", categoryId)
                .param("sourceUrl", "https://example.com/" + documentId).update();
        jdbcClient.sql("""
                INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path, content,
                    char_count, embedding, embedding_model)
                VALUES (:id, :documentId, :categoryId, 0, NULL, '体检项目包括血常规。',
                    10, CAST(:embedding AS vector), 'stub-embedding')
                """).param("id", chunkId).param("documentId", documentId)
                .param("categoryId", categoryId)
                .param("embedding", buildPlaceholderVector())
                .update();
    }

    /** kb_chunk 是 vector(1024)：给一个单位轴向量占位。 */
    private static com.pgvector.PGvector buildPlaceholderVector() {
        float[] values = new float[1024];
        values[0] = 1.0f;
        return new com.pgvector.PGvector(values);
    }


    private tools.jackson.databind.JsonNode perform(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
            int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(builder.with(ip()))
                .andExpect(status().is(expectedStatus)).andReturn();
        return tools.jackson.databind.json.JsonMapper.builder().build()
                .readTree(result.getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor ip() {
        int n = IP_COUNTER.getAndIncrement();
        return request -> {
            request.setRemoteAddr("10.14." + (n / 250 + 1) + "." + (n % 250 + 1));
            return request;
        };
    }

    private String createCategory(String name) throws Exception {
        return perform(post("/api/v1/categories")
                .contentType("application/json")
                .content("{\"name\":\"" + name + "-" + UUID.randomUUID().toString().substring(0, 8)
                        + "\",\"description\":\"统计测试库描述\"}"), 201)
                .path("data").path("id").asString();
    }

    private String createMemo(String content, String categoryId) throws Exception {
        return perform(post("/api/v1/memos")
                .contentType("application/json")
                .content("{\"content\":\"" + content + "\",\"categoryId\":\"" + categoryId + "\"}"), 201)
                .path("data").path("id").asString();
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

    private java.util.stream.Stream<tools.jackson.databind.JsonNode> streamOf(
            tools.jackson.databind.JsonNode array) {
        java.util.List<tools.jackson.databind.JsonNode> nodes = new java.util.ArrayList<>();
        array.forEach(nodes::add);
        return nodes.stream();
    }
}
