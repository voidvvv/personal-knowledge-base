package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 17.5.1/17.5.2 memo ingestion pipeline tests (batch 2).
 */
class MemoIngestionIntegrationTest extends AbstractIntegrationTest {

    private static final AtomicInteger IP_COUNTER = new AtomicInteger(2000);

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private com.zhaokx.personalkb.document.application.DocumentProcessingService processingService;

    @Autowired
    private org.springframework.test.web.servlet.MockMvc mockMvc;

    @Test
    void memo_goesThroughPipeline_andBecomesReadyWithOneChunk() throws Exception {
        String memoId = createMemo("联系人王工 13800000000");
        awaitReady(memoId);
        assertThat(statusOf(memoId)).isEqualTo("READY");
        assertThat(chunkCountOf(memoId)).isEqualTo(1);
        assertThat(chunkContentOf(memoId)).isEqualTo("联系人王工 13800000000");
        assertThat(headingPathOf(memoId)).isNull();
        assertThat(fullTextOf(memoId)).isEqualTo("联系人王工 13800000000");
    }

    @Test
    void memo_update_reingests_andReplacesChunks() throws Exception {
        String memoId = createMemo("联系人王工");
        awaitReady(memoId);
        mockMvc.perform(put("/api/v1/memos/" + memoId).with(nextIp())
                        .contentType("application/json")
                        .content("{\"content\":\"联系人李工\",\"version\":0}"))
                .andExpect(status().isOk());
        awaitReady(memoId);
        assertThat(chunkContentOf(memoId)).isEqualTo("联系人李工");
        assertThat(chunkCountOf(memoId)).isEqualTo(1);
    }

    @Test
    void memo_blankSynthesizedText_becomesReadyWithZeroChunks() throws Exception {
        String memoId = createMemo("占位正文");
        awaitReady(memoId);
        jdbcClient.sql("UPDATE kb_memo SET content = '' WHERE document_id = ?::uuid")
                .param(memoId).update();
        jdbcClient.sql("""
                UPDATE kb_document SET status = 'PENDING', processing_attempts = 0,
                    ingest_revision = ingest_revision + 1, updated_at = now()
                WHERE id = ?::uuid
                """).param(memoId).update();
        processingService.process(java.util.UUID.fromString(memoId));
        assertThat(statusOf(memoId)).isEqualTo("READY");
        assertThat(chunkCountOf(memoId)).isEqualTo(0);
        assertThat(chunkCountRows(memoId)).isEqualTo(0);
    }

    // ---------- helpers ----------

    private String createMemo(String content) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/memos").with(nextIp())
                        .contentType("application/json")
                        .content("{\"content\":\"" + content + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return com.jayway.jsonpath.JsonPath.read(readBody(result), "$.data.id").toString();
    }

    private String readBody(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private RequestPostProcessor nextIp() {
        int n = IP_COUNTER.getAndIncrement();
        return request -> {
            request.setRemoteAddr("10.12." + (n / 250 + 1) + "." + (n % 250 + 1));
            return request;
        };
    }

    private void awaitReady(String memoId) throws Exception {
        java.time.Instant deadline = java.time.Instant.now().plusSeconds(10);
        while (!"READY".equals(statusOf(memoId))) {
            if (java.time.Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("memo not READY within 10s: " + statusOf(memoId));
            }
            Thread.sleep(100);
        }
    }

    private String statusOf(String memoId) {
        return jdbcClient.sql("SELECT status FROM kb_document WHERE id = ?::uuid")
                .param(memoId).query(String.class).optional().orElse("MISSING");
    }

    private long chunkCountOf(String memoId) {
        return jdbcClient.sql("SELECT chunk_count FROM kb_document WHERE id = ?::uuid")
                .param(memoId).query(Long.class).single();
    }

    private long chunkCountRows(String memoId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM kb_chunk WHERE document_id = ?::uuid")
                .param(memoId).query(Long.class).single();
    }

    private String chunkContentOf(String memoId) {
        return jdbcClient.sql("SELECT content FROM kb_chunk WHERE document_id = ?::uuid")
                .param(memoId).query(String.class).single();
    }

    private String headingPathOf(String memoId) {
        return jdbcClient.sql("SELECT heading_path FROM kb_chunk WHERE document_id = ?::uuid")
                .param(memoId).query(String.class).optional().orElse(null);
    }

    private String fullTextOf(String memoId) {
        return jdbcClient.sql("SELECT t.content FROM kb_document_text t WHERE t.document_id = ?::uuid")
                .param(memoId).query(String.class).single();
    }
}
