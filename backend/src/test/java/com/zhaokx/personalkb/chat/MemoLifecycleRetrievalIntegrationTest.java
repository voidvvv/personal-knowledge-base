package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.chat.support.ChatTestFixturesConfig;
import com.zhaokx.personalkb.document.domain.ContextFact;
import com.zhaokx.personalkb.document.domain.SourceType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * docs/05 §2.9（评审批次）：清除正文与“编辑期间保住最后已发布版本”在真实检索链路上的回归。
 * 从 MemoRetrievalIntegrationTest 拆出来，避免单文件超过 checkstyle 的 800 行上限。
 */
@org.springframework.context.annotation.Import(ChatTestFixturesConfig.class)
class MemoLifecycleRetrievalIntegrationTest extends ChatIntegrationBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private com.zhaokx.personalkb.chat.application.ChatRetrievalService retrievalService;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private com.zhaokx.personalkb.llm.EmbeddingGateway embeddingGateway;

    @Autowired
    private com.zhaokx.personalkb.chat.application.ChatMessageStore chatMessageStore;

    @Autowired
    private com.zhaokx.personalkb.document.application.DocumentProcessingService processingService;

    @Autowired
    private com.zhaokx.personalkb.document.domain.ChunkRepository chunkRepository;

    private double[] queryVector(String question) {
        return embeddingGateway.embed(java.util.List.of(question)).vectors().getFirst();
    }

    private List<RetrievedChunk> retrieve(List<String> categoryIds, String question) {
        List<UUID> ids = categoryIds.stream().map(UUID::fromString).toList();
        return retrievalService.retrieve(ids, question, List.of(), Instant.now()).sources();
    }

    @Test
    @SuppressWarnings("checkstyle:MethodLength")
    void purge_afterEditFactAndCitation_clearsSnapshots_lateChatWriteBackStaysBlank() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000 王工");
        awaitReady(memoId);
        // 先编辑：留原文修订快照
        mockMvc.perform(put("/api/v1/memos/" + memoId).with(nextIp())
                        .contentType("application/json")
                        .content("{\"version\":0,\"content\":\"体检预约电话 13800000000 李工\"}"))
                .andExpect(status().isOk());
        awaitReady(memoId);
        // 建事实（带证据）
        String subject = "清除项目-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/memos/" + memoId + "/facts").with(nextIp())
                        .contentType("application/json")
                        .content("""
                                {"subjectKey":"%s","attributeKey":"值班电话","valueType":"PHONE",
                                 "valueText":"13800000000","validFrom":"2026-01-01","evidenceText":"原文证据",
                                 "confirm":true}
                                """.formatted(subject)))
                .andExpect(status().isCreated());
        // 引用快照：先让一次真实问答落库
        chatGateway.mainAnswer.set("值班电话是 13800000000[1]");
        askAndCollect("体检预约电话是多少");
        UUID memoDocId = UUID.fromString(memoId);
        java.util.Map<String, Object> before = jdbc.sql(
                        "SELECT content, document_title FROM chat_citation WHERE document_id = :id")
                .param("id", memoDocId).query().singleRow();
        assertThat(before.get("content")).isEqualTo("体检预约电话 13800000000 李工");

        // 另一条无关备忘的引用：清除不能误伤（内容带体检关键词，受控向量才能入库）
        String unrelated = createMemo("无关体检备忘 13911111111");
        awaitReady(unrelated);
        UUID unrelatedId = UUID.fromString(unrelated);
        chatMessageStore.saveCompleteAnswer(UUID.randomUUID(), UUID.fromString(sessionId), null,
                "无关回答", "mock-chat", null, List.of(new RetrievedChunk(UUID.randomUUID(), unrelatedId,
                        "无关体检备忘 13911111111", "M4测试库", 0, "", "无关体检备忘 13911111111", 1, 0.9f,
                        SourceType.MEMO, Instant.now())));

        mockMvc.perform(post("/api/v1/memos/" + memoId + "/purge").with(nextIp()))
                .andExpect(status().isOk());

        // 1) 旧引用快照正文与标题清空；无关聊天原样保留
        java.util.Map<String, Object> purgedCitation = jdbc.sql(
                        "SELECT content, document_title FROM chat_citation WHERE document_id = :id")
                .param("id", memoDocId).query().singleRow();
        assertThat(purgedCitation.get("content")).isEqualTo("");
        assertThat(purgedCitation.get("document_title")).isEqualTo("已清除的备忘");
        assertThat(jdbc.sql("SELECT content FROM chat_citation WHERE document_id = :id")
                .param("id", unrelatedId).query(String.class).single()).isEqualTo("无关体检备忘 13911111111");

        // 2) 清除后仍在收尾的聊天落库（模拟回答晚于清除提交）不能再写回正文
        chatMessageStore.saveCompleteAnswer(UUID.randomUUID(), UUID.fromString(sessionId), null,
                "迟到的回答", "mock-chat", null, List.of(new RetrievedChunk(UUID.randomUUID(), memoDocId,
                        "体检预约电话 13800000000 李工", "M4测试库", 0, "",
                        "体检预约电话 13800000000 李工", 1, 0.9f, SourceType.MEMO, Instant.now())));
        assertThat(jdbc.sql("SELECT count(*) FROM chat_citation WHERE document_id = :id")
                .param("id", memoDocId).query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("""
                        SELECT count(*) FROM chat_citation
                        WHERE document_id = :id AND (content <> '' OR document_title <> '已清除的备忘')
                        """).param("id", memoDocId).query(Long.class).single()).isZero();

        // 3) 检索不再命中；修订与事实读回也不再有正文/证据
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少"))
                .extracting(RetrievedChunk::documentId)
                .doesNotContain(memoDocId);
        assertThat(jdbc.sql("SELECT content FROM kb_memo_revision WHERE document_id = :id")
                .param("id", memoDocId).query(String.class).single()).isEmpty();
        java.util.Map<String, Object> fact = jdbc.sql(
                        "SELECT value_text, evidence_text FROM kb_memo_fact WHERE document_id = :id")
                .param("id", memoDocId).query().singleRow();
        assertThat(fact.get("value_text")).isEqualTo("");
        assertThat(fact.get("evidence_text")).isNull();
        assertThat(jdbc.sql("SELECT content FROM kb_document_text WHERE document_id = :id")
                .param("id", memoDocId).query(String.class).optional().orElse("")).isEmpty();
    }

    // ---------- docs/05 §2.9：编辑/重向量化期间保住最后已发布版本 ----------

    @Test
    @SuppressWarnings("checkstyle:MethodLength")
    void editWhileReembedding_keepsLastPublishedContentAndMetadata_switchOnPublish() throws Exception {
        Instant oldFrom = Instant.now().minusSeconds(86400 * 2).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Instant oldUntil = Instant.now().plusSeconds(86400 * 2).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Instant newUntil = Instant.now().plusSeconds(86400 * 4).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Instant oldOccurred = Instant.parse("2026-10-10T02:00:00Z");
        Instant newOccurred = Instant.parse("2026-12-12T02:00:00Z");
        String oldTitle = "体检预约电话 13800000000 王工";
        String newTitle = "体检预约电话 13911111111 李工";
        String memoId = createMemo(oldTitle, oldFrom, oldUntil, oldOccurred);
        awaitReady(memoId);
        UUID id = UUID.fromString(memoId);
        // 模拟“修改事务已提交、后台还没写新切片”：只改文档行/正文与版本/入库代号（不触发异步入队）
        assertThat(jdbc.sql("""
                        UPDATE kb_document SET status = 'PENDING', error_code = NULL, error_message = NULL,
                            title = :title, processing_attempts = 0,
                            ingest_revision = ingest_revision + 1, version = version + 1, updated_at = now()
                        WHERE id = :id AND source_type = 'MEMO' AND version = 0
                        """).param("id", id).param("title", newTitle).update()).isEqualTo(1);
        jdbc.sql("""
                        UPDATE kb_memo SET content = :content, occurred_at = :occurredAt,
                            valid_from = :validFrom, valid_until = :validUntil, updated_at = now()
                        WHERE document_id = :id
                        """).param("id", id).param("content", newTitle)
                .param("occurredAt", java.sql.Timestamp.from(newOccurred))
                .param("validFrom", java.sql.Timestamp.from(oldFrom))
                .param("validUntil", java.sql.Timestamp.from(newUntil))
                .update();

        // 旧发布切片还在：内容与随版本生效的元数据都必须是旧版本
        assertThat(jdbc.sql("SELECT count(*) FROM kb_chunk WHERE document_id = :id AND ingest_revision = 0")
                .param("id", id).query(Long.class).single()).isEqualTo(1);
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少"))
                .extracting(RetrievedChunk::content)
                .containsExactly(oldTitle);
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少"))
                .extracting(RetrievedChunk::documentTitle)
                .containsExactly(oldTitle);
        var oldRows = relevantRows("体检预约电话是多少");
        assertThat(oldRows).hasSize(1);
        assertThat(oldRows.getFirst().documentVersion()).isZero();
        assertThat(oldRows.getFirst().memoValidUntil()).isEqualTo(oldUntil);
        assertThat(oldRows.getFirst().memoOccurredAt()).isEqualTo(oldOccurred);

        // 向量化失败（状态 FAILED）：旧内容与旧元数据依然可检索
        jdbc.sql("UPDATE kb_document SET status = 'FAILED' WHERE id = :id").param("id", id).update();
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少"))
                .extracting(RetrievedChunk::content)
                .containsExactly(oldTitle);
        assertThat(relevantRows("体检预约电话是多少").getFirst().memoOccurredAt()).isEqualTo(oldOccurred);

        // 后台重试成功、原子切换：内容、标题、版本、有效期、事件时间一起切换
        jdbc.sql("UPDATE kb_document SET status = 'PENDING', processing_attempts = 0 WHERE id = :id")
                .param("id", id).update();
        processingService.process(id);
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少"))
                .extracting(RetrievedChunk::content, RetrievedChunk::documentTitle)
                .containsExactly(tuple(newTitle, newTitle));
        var newRows = relevantRows("体检预约电话是多少");
        assertThat(newRows).hasSize(1);
        assertThat(newRows.getFirst().documentVersion()).isEqualTo(1);
        assertThat(newRows.getFirst().memoValidUntil()).isEqualTo(newUntil);
        assertThat(newRows.getFirst().memoOccurredAt()).isEqualTo(newOccurred);
        assertThat(jdbc.sql("SELECT count(*) FROM kb_chunk WHERE document_id = :id").param("id", id)
                .query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT published_ingest_revision = ingest_revision FROM kb_document WHERE id = :id")
                .param("id", id).query(Boolean.class).single()).isTrue();
    }

    // ---------- docs/05 §2.9：显式有效期修改立即覆盖已发布元数据 ----------

    @Test
    void updateValidity_isImmediateForPublishedChunks() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000 王工", null,
                Instant.now().plusSeconds(86400 * 2), null);
        awaitReady(memoId);
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少")).hasSize(1);

        // 显式改成已过期：不重新向量化，下一次检索立即看不到
        mockMvc.perform(put("/api/v1/memos/" + memoId + "/validity").with(nextIp())
                        .contentType("application/json")
                        .content("{\"validUntil\":\"2020-01-01\"}"))
                .andExpect(status().isOk());
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少")).isEmpty();

        // 显式清除有效期：立即恢复
        mockMvc.perform(put("/api/v1/memos/" + memoId + "/validity").with(nextIp())
                        .contentType("application/json").content("{}"))
                .andExpect(status().isOk());
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少")).hasSize(1);
    }

    // ---------- docs/05 §2.11：已发布切片的证据按发布版本划界 ----------

    @Test
    @SuppressWarnings("checkstyle:MethodLength")
    void draftBoundFactEvidence_notAttachedToOldPublishedChunk_untilPublish() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000 王工");
        awaitReady(memoId);
        String subject = "版本边界-" + UUID.randomUUID().toString().substring(0, 8);
        createFactViaApi(memoId, subject, "值班电话", "13800000001", "旧证据甲", "2026-01-01");
        createFactViaApi(memoId, subject, "备用电话", "13800000002", "独立旧证据", "2026-01-01");
        assertThat(factsByAttribute(retrieve(List.of(categoryId), "体检预约电话是多少").getFirst()))
                .containsKeys("值班电话", "备用电话");
        ContextFact oldValue = factsByAttribute(retrieve(List.of(categoryId), "体检预约电话是多少").getFirst())
                .get("值班电话");
        assertThat(oldValue.valueText()).isEqualTo("13800000001");
        assertThat(oldValue.evidenceText()).isEqualTo("旧证据甲");
        assertThat(oldValue.sourceRevision()).isZero();

        // 模拟编辑事务已提交、发布还停在 PENDING：正文/版本/入库代号进入 v1
        jdbc.sql("""
                UPDATE kb_document SET status = 'PENDING', title = '体检预约电话 13911111111 李工',
                    version = 1, ingest_revision = 1, processing_attempts = 0, updated_at = now()
                WHERE id = :id
                """).param("id", UUID.fromString(memoId)).update();
        jdbc.sql("UPDATE kb_memo SET content = '体检预约电话 13911111111 李工', updated_at = now()"
                + " WHERE document_id = :id").param("id", UUID.fromString(memoId)).update();
        // v1 事实绑定到草稿正文，并关闭同一对象的 v0 事实
        createFactViaApi(memoId, subject, "值班电话", "13900000001", "新证据乙", "2026-12-01");

        // 旧发布切片仍只能看到 v0 事实：被 v1 关闭的那条也保留（如实标注 sourceRevision=0），
        // 且不能出现 v1 的值/证据；独立旧事实保留。
        ContextFact draftViewOld = factsByAttribute(
                retrieve(List.of(categoryId), "体检预约电话是多少").getFirst()).get("值班电话");
        assertThat(draftViewOld.valueText()).isEqualTo("13800000001");
        assertThat(draftViewOld.evidenceText()).isEqualTo("旧证据甲");
        assertThat(draftViewOld.sourceRevision()).isZero();
        assertThat(draftViewOld.validUntil()).isNull();
        assertThat(factsByAttribute(retrieve(List.of(categoryId), "体检预约电话是多少").getFirst()))
                .containsKey("备用电话");
        assertThat(factsByAttribute(retrieve(List.of(categoryId), "体检预约电话是多少").getFirst()).values())
                .extracting(ContextFact::valueText)
                .doesNotContain("13900000001");

        // 入库失败也维持旧证据，不能长期混入 v1 的值/证据
        jdbc.sql("UPDATE kb_document SET status = 'FAILED' WHERE id = :id")
                .param("id", UUID.fromString(memoId)).update();
        assertThat(factsByAttribute(retrieve(List.of(categoryId), "体检预约电话是多少").getFirst())
                .get("值班电话").valueText()).isEqualTo("13800000001");

        // v1 发布后：新事实接管同一对象；独立 v0 事实仍保留并标注旧来源版本
        jdbc.sql("UPDATE kb_document SET status = 'PENDING', processing_attempts = 0 WHERE id = :id")
                .param("id", UUID.fromString(memoId)).update();
        processingService.process(UUID.fromString(memoId));
        Map<String, ContextFact> published = factsByAttribute(
                retrieve(List.of(categoryId), "体检预约电话是多少").getFirst());
        assertThat(published.get("值班电话").valueText()).isEqualTo("13900000001");
        assertThat(published.get("值班电话").evidenceText()).isEqualTo("新证据乙");
        assertThat(published.get("值班电话").sourceRevision()).isEqualTo(1);
        assertThat(published.get("备用电话").valueText()).isEqualTo("13800000002");
        assertThat(published.get("备用电话").sourceRevision()).isZero();
    }

    /** 把一条命中切片的事实按属性键索引（同一对象的不同属性是独立事实）。 */
    private Map<String, ContextFact> factsByAttribute(RetrievedChunk chunk) {
        return chunk.facts().stream().collect(java.util.stream.Collectors.toMap(
                ContextFact::attributeKey, fact -> fact));
    }

    private JsonNode createFactViaApi(String memoId, String subject, String attribute, String value,
            String evidence, String validFrom) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/memos/" + memoId + "/facts").with(nextIp())
                        .contentType("application/json")
                        .content("""
                                {"subjectKey":"%s","attributeKey":"%s","valueType":"PHONE",
                                 "valueText":"%s","validFrom":"%s","evidenceText":"%s","confirm":true}
                                """.formatted(subject, attribute, value, validFrom, evidence)))
                .andExpect(status().isCreated())
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(
                java.nio.charset.StandardCharsets.UTF_8)).path("data");
    }

    private java.util.List<com.zhaokx.personalkb.document.domain.ChunkRepository.RelevantChunk>
            relevantRows(String question) {
        return chunkRepository.searchRelevant(new com.zhaokx.personalkb.document.domain.ChunkRepository
                .RetrievalQuery(List.of(UUID.fromString(categoryId)), queryVector(question),
                10, 0.5, 0.5, null, Instant.now(), Instant.now(), null, null, 5));
    }

    private String createMemo(String content) throws Exception {
        return createMemo(content, null, null, null);
    }

    private String createMemo(String content, Instant validFrom, Instant validUntil, Instant occurredAt)
            throws Exception {
        StringBuilder body = new StringBuilder("{\"content\":\"").append(content)
                .append("\",\"categoryId\":\"").append(categoryId).append("\"");
        if (validFrom != null) {
            body.append(",\"validFrom\":\"").append(validFrom).append("\"");
        }
        if (validUntil != null) {
            body.append(",\"validUntil\":\"").append(validUntil).append("\"");
        }
        if (occurredAt != null) {
            body.append(",\"occurredAt\":\"").append(occurredAt).append("\"");
        }
        body.append("}");
        MvcResult result = mockMvc.perform(post("/api/v1/memos").with(nextIp())
                        .contentType("application/json").content(body.toString()))
                .andExpect(status().isCreated())
                .andReturn();
        return com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
                "$.data.id").toString();
    }

    private void awaitReady(String memoId) throws Exception {
        Instant deadline = Instant.now().plusSeconds(10);
        while (!"READY".equals(jdbc.sql("SELECT status FROM kb_document WHERE id = ?::uuid")
                .param(memoId).query(String.class).optional().orElse("MISSING"))) {
            if (Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("memo not READY in 10s: " + memoId);
            }
            Thread.sleep(100);
        }
    }

    /** 发一条消息并收集 SSE 全文（只为触发引用快照落库）。 */
    private String askAndCollect(String question) throws Exception {
        org.springframework.test.web.servlet.MvcResult async = mockMvc.perform(
                        post("/api/v1/chat/sessions/" + sessionId + "/messages").with(nextIp())
                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                .content("{\"question\":\"" + question + "\"}")
                                .accept(org.springframework.http.MediaType.TEXT_EVENT_STREAM))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request()
                        .asyncStarted())
                .andReturn();
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .asyncDispatch(async))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }
}
