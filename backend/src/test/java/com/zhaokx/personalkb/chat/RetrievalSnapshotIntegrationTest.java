package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.chat.support.ChatTestFixturesConfig;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RetrievalQuery;
import com.zhaokx.personalkb.document.domain.ContextFact;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * docs/05 §2.12：切片查询与事实查询必须在同一快照里。
 *
 * <p>用 spy 在 searchRelevant 返回后卡住，另起一条已提交的发布（published_version 0→1、
 * v1 事实接管 v0），再放行事实查询。REPEATABLE READ 下事实读仍看旧快照，返回的旧切片
 * 只会带 v0 事实；若是原来的 READ COMMITTED，事实查询会看到 v1 并把新证据挂到旧切片。
 */
@org.springframework.context.annotation.Import(ChatTestFixturesConfig.class)
class RetrievalSnapshotIntegrationTest extends ChatIntegrationBase {

    @MockitoSpyBean
    private ChunkRepository chunkRepository;

    @Autowired
    private com.zhaokx.personalkb.chat.application.ChatRetrievalService retrievalService;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @SuppressWarnings("checkstyle:MethodLength")
    void publicationBetweenChunkAndFactsReads_doesNotMixOldChunkWithNewEvidence() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000 王工");
        awaitReady(memoId);
        UUID documentId = UUID.fromString(memoId);
        String subject = "同快照-" + UUID.randomUUID().toString().substring(0, 8);
        createFactViaApi(memoId, subject, "13800000001", "旧证据");

        AtomicBoolean firstChunkRead = new AtomicBoolean(true);
        CountDownLatch chunkReturned = new CountDownLatch(1);
        CountDownLatch releaseFacts = new CountDownLatch(1);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            if (firstChunkRead.compareAndSet(true, false)) {
                chunkReturned.countDown();
                if (!releaseFacts.await(15, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("等待发布超时");
                }
            }
            return result;
        }).when(chunkRepository).searchRelevant(any(RetrievalQuery.class));

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<com.zhaokx.personalkb.chat.application.ChatRetrievalService.RetrievalResult> future =
                    pool.submit(() -> retrievalService.retrieve(List.of(UUID.fromString(categoryId)),
                            "体检预约电话是多少", List.of(), Instant.now()));
            assertThat(chunkReturned.await(10, TimeUnit.SECONDS)).isTrue();

            // 在两条读之间提交一次“发布”：v0 事实关闭、v1 事实接管、published_version=1
            UUID newFactId = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO kb_memo_fact (id, document_id, category_id, subject_key, attribute_key,
                        value_type, value_text, valid_from, recorded_at, source_revision,
                        evidence_start, evidence_end, evidence_text, status)
                    VALUES (:id, :documentId, :categoryId, :subject, '值班电话', 'PHONE', '13900000001',
                        '2026-12-01T00:00:00Z', now(), 1, 0, 5, '新证据', 'CANDIDATE')
                    """).param("id", newFactId).param("documentId", documentId)
                    .param("categoryId", UUID.fromString(categoryId)).param("subject", subject).update();
            jdbc.sql("""
                    UPDATE kb_memo_fact SET valid_until = '2026-12-01T00:00:00Z', superseded_by = :newId,
                        updated_at = now()
                    WHERE document_id = :documentId AND subject_key = :subject
                      AND attribute_key = '值班电话' AND source_revision = 0
                    """).param("newId", newFactId).param("documentId", documentId)
                    .param("subject", subject).update();
            jdbc.sql("UPDATE kb_memo_fact SET status = 'CONFIRMED' WHERE id = :id")
                    .param("id", newFactId).update();
            jdbc.sql("""
                    UPDATE kb_document SET version = 1, published_version = 1, published_memo_valid_from = NULL,
                        published_memo_valid_until = NULL, updated_at = now() WHERE id = :id
                    """).param("id", documentId).update();
            jdbc.sql("UPDATE kb_memo SET content = '体检预约电话 13900000001 李工' WHERE document_id = :id")
                    .param("id", documentId).update();
            releaseFacts.countDown();

            var result = future.get(15, TimeUnit.SECONDS);
            RetrievedChunk chunk = result.sources().getFirst();
            assertThat(chunk.content()).isEqualTo("体检预约电话 13800000000 王工");
            assertThat(chunk.facts()).extracting(ContextFact::valueText).containsExactly("13800000001");
            assertThat(chunk.facts()).extracting(ContextFact::evidenceText).containsExactly("旧证据");
        } finally {
            releaseFacts.countDown();
            pool.shutdownNow();
        }
    }

    private String createMemo(String content) throws Exception {
        var result = mockMvc.perform(post("/api/v1/memos").with(nextIp())
                        .contentType("application/json")
                        .content("{\"content\":\"" + content + "\",\"categoryId\":\"" + categoryId + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
                "$.data.id").toString();
    }

    private void createFactViaApi(String memoId, String subject, String value, String evidence)
            throws Exception {
        mockMvc.perform(post("/api/v1/memos/" + memoId + "/facts").with(nextIp())
                        .contentType("application/json")
                        .content("""
                                {"subjectKey":"%s","attributeKey":"值班电话","valueType":"PHONE",
                                 "valueText":"%s","validFrom":"2026-01-01","evidenceText":"%s","confirm":true}
                                """.formatted(subject, value, evidence)))
                .andExpect(status().isCreated());
    }

    private void awaitReady(String memoId) throws Exception {
        Instant deadline = Instant.now().plusSeconds(10);
        while (!"READY".equals(jdbc.sql("SELECT status FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(memoId)).query(String.class).optional().orElse("MISSING"))) {
            if (Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("memo not READY in 10s");
            }
            Thread.sleep(100);
        }
    }
}
