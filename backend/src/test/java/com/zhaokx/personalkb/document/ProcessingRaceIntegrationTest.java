package com.zhaokx.personalkb.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.application.IngestionWorker;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.support.SampleFiles;
import com.zhaokx.personalkb.llm.EmbeddingBatch;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import com.zhaokx.personalkb.llm.LlmException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A1（M2 评审）：处理中途被巡检重置的竞态。旧处理者在失去处理权后必须放弃写入：
 * 不 markReady、不 markFailed、不写切片，文档保持 PENDING 等待重新入队；
 * 重新入队后正常处理为 READY 且无重复切片。
 */
class ProcessingRaceIntegrationTest extends AbstractIntegrationTest {

    static final CountDownLatch EMBED_ENTERED = new CountDownLatch(1);
    static final CountDownLatch EMBED_RELEASE = new CountDownLatch(1);
    static final CountDownLatch EMBED_DONE = new CountDownLatch(1);

    @TestConfiguration
    static class BlockingGatewayConfig {
        @Bean
        @Primary
        EmbeddingGateway blockingEmbeddingGateway() {
            return inputs -> {
                EMBED_ENTERED.countDown();
                try {
                    EMBED_RELEASE.await(60, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new LlmException(ErrorCode.EMBEDDING_FAILED, "测试网关被中断", ex);
                }
                List<double[]> vectors = new java.util.ArrayList<>();
                for (int i = 0; i < inputs.size(); i++) {
                    double[] v = new double[1024];
                    v[0] = 0.5;
                    vectors.add(v);
                }
                EMBED_DONE.countDown();
                return new EmbeddingBatch(vectors, "stub-embedding", 1024);
            };
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private IngestionWorker worker;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    void staleResetMidProcessing_oldAttemptAbandons_documentStaysPendingThenReadiesOnRequeue() throws Exception {
        String categoryId = createCategory();
        String documentId = upload(categoryId);

        // worker 线程已认领并进入向量化（被闩锁挡住）
        assertThat(EMBED_ENTERED.await(30, TimeUnit.SECONDS)).isTrue();
        // 模拟处理已持续超过巡检阈值
        jdbcClient.sql("UPDATE kb_document SET updated_at = now() - interval '20 minutes' WHERE id = :id")
                .param("id", UUID.fromString(documentId)).update();
        assertThat(documentRepository.resetStaleProcessing(IngestionWorker.STALE_PROCESSING_MINUTES)).isEqualTo(1);
        assertThat(docStatus(documentId)).isEqualTo("PENDING");

        // 放行旧处理者：它向量化完成后必须放弃写入
        EMBED_RELEASE.countDown();
        assertThat(EMBED_DONE.await(30, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(500); // 留给中止路径在内存里走完（心跳失败 → ProcessingAbandonedException）

        // 旧处理者既不 markReady、也不 markFailed：保持 PENDING，无切片，无错误码
        assertThat(docStatus(documentId)).isEqualTo("PENDING");
        assertThat(attempts(documentId)).isEqualTo(1);
        assertThat(chunkRows(documentId)).isZero();
        assertThat(errorCode(documentId)).isNull();

        // 巡检重新入队后正常处理为 READY，无重复切片
        worker.inspect();
        assertThat(awaitStatus(documentId, "READY")).isEqualTo("READY");
        long chunks = chunkRows(documentId);
        assertThat(chunks).isEqualTo(longField(documentId, "chunk_count"));
        assertThat(distinctChunkIndexes(documentId)).isEqualTo(chunks);
        assertThat(errorCode(documentId)).isNull();
    }

    // ---- helpers ----

    /**
     * M1 评审（必须改 1）：夹具建库绕开应用层，jdbcClient 直插 kb_category。
     * 走 API 会触发 16.10 的"事务提交后向量化描述"，而该调用会被本类的 @Primary 阻塞网关挡住：
     * 测试线程在网关里空等 60 秒，还提前消耗掉 EMBED_ENTERED 闩锁，使主流程的同步点失效
     * （resetStaleProcessing 与 worker 认领文档之间只剩毫秒级竞速）。直插后，阻塞网关只服务
     * 文档向量化，EMBED_ENTERED 仅由 worker 线程触发，恢复本用例原本的同步协议。
     */
    private String createCategory() {
        var id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO kb_category (id, name, description)
                VALUES (:id, :name, :description)
                """)
                .param("id", id)
                .param("name", "竞态-" + id.toString().substring(0, 8))
                .param("description", "竞态测试描述")
                .update();
        return id.toString();
    }

    private String upload(String categoryId) throws Exception {
        var filePart = new org.springframework.mock.web.MockMultipartFile(
                "file", "竞态样例.txt", "application/octet-stream", SampleFiles.txt());
        var result = mockMvc.perform(multipart("/api/v1/documents")
                        .file(filePart)
                        .param("categoryId", categoryId)
                        .with(request -> {
                            request.setRemoteAddr("10.21.2.9");
                            return request;
                        }))
                .andExpect(status().isAccepted())
                .andReturn();
        return json(result).path("data").path("results").get(0).path("documentId").asString();
    }

    private String docStatus(String documentId) {
        return jdbcClient.sql("SELECT status FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(documentId)).query(String.class).optional().orElse(null);
    }

    private int attempts(String documentId) {
        Integer attempts = jdbcClient.sql("SELECT processing_attempts FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(documentId)).query(Integer.class).single();
        return attempts == null ? 0 : attempts;
    }

    private long chunkRows(String documentId) {
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM kb_chunk WHERE document_id = :id")
                .param("id", UUID.fromString(documentId)).query(Long.class).single();
        return count == null ? 0 : count;
    }

    private long distinctChunkIndexes(String documentId) {
        Long count = jdbcClient.sql("SELECT COUNT(DISTINCT chunk_index) FROM kb_chunk WHERE document_id = :id")
                .param("id", UUID.fromString(documentId)).query(Long.class).single();
        return count == null ? 0 : count;
    }

    private long longField(String documentId, String column) {
        Long value = jdbcClient.sql("SELECT " + column + " FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(documentId)).query(Long.class).single();
        return value == null ? 0 : value;
    }

    private String errorCode(String documentId) {
        return jdbcClient.sql("SELECT error_code FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(documentId)).query(String.class).optional().orElse(null);
    }

    private String awaitStatus(String documentId, String... statuses) throws Exception {
        long deadline = System.currentTimeMillis() + 60000;
        String last = docStatus(documentId);
        while (System.currentTimeMillis() < deadline) {
            last = docStatus(documentId);
            for (String s : statuses) {
                if (s.equals(last)) {
                    return last;
                }
            }
            Thread.sleep(150);
        }
        throw new AssertionError("等待状态超时: " + last);
    }

    private JsonNode json(org.springframework.test.web.servlet.MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
