package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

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

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @SuppressWarnings("checkstyle:MethodLength")
    void delete_clearsSavedCitationWithoutChangingAnswer(boolean force) throws Exception {
        String memoId = createMemo("体检预约电话 13800000000 王工");
        awaitReady(memoId);
        // 先编辑并发布新版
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
        String unrelatedCategoryId = createCategory("不删的库-" + UUID.randomUUID());
        String unrelated = createMemoInCategory("无关体检备忘 13911111111", unrelatedCategoryId);
        awaitReady(unrelated);
        UUID unrelatedId = UUID.fromString(unrelated);
        chatMessageStore.saveCompleteAnswer(UUID.randomUUID(), UUID.fromString(sessionId), null,
                "无关回答", "mock-chat", null, List.of(new RetrievedChunk(UUID.randomUUID(), unrelatedId,
                        "无关体检备忘 13911111111", "M4测试库", 0, "", "无关体检备忘 13911111111", 1, 0.9f,
                        SourceType.MEMO, Instant.now())));

        mockMvc.perform(delete("/api/v1/documents/" + memoId).with(nextIp()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOCUMENT_STATE_CONFLICT"));
        assertThat(jdbc.sql("SELECT content FROM chat_citation WHERE document_id = :id")
                .param("id", memoDocId).query(String.class).single()).isEqualTo(before.get("content"));
        assertThat(jdbc.sql("SELECT 1 FROM kb_memo WHERE document_id = :id")
                .param("id", memoDocId).query(Integer.class).optional()).contains(1);

        removeMemo(memoId, force);

        // 1) 旧引用快照正文与标题清空；无关聊天原样保留
        java.util.Map<String, Object> purgedCitation = jdbc.sql(
                        "SELECT content, document_title FROM chat_citation WHERE document_id = :id")
                .param("id", memoDocId).query().singleRow();
        assertThat(purgedCitation.get("content")).isEqualTo("");
        assertThat(purgedCitation.get("document_title")).isEqualTo("已删除的备忘");
        assertThat(jdbc.sql("SELECT content FROM chat_citation WHERE document_id = :id")
                .param("id", unrelatedId).query(String.class).single()).isEqualTo("无关体检备忘 13911111111");

        mockMvc.perform(get("/api/v1/chat/sessions/" + sessionId + "/messages").with(nextIp()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[?(@.content == '值班电话是 13800000000[1]')]"
                        + ".citations[0].content").value(org.hamcrest.Matchers.hasItem("")));
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少"))
                .extracting(RetrievedChunk::documentId).doesNotContain(memoDocId);
        assertThat(jdbc.sql("SELECT count(*) FROM kb_memo_fact WHERE document_id = :id")
                .param("id", memoDocId).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM kb_document_text WHERE document_id = :id")
                .param("id", memoDocId).query(Long.class).single()).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void deleteAndCitationWrite_areSerializedInEitherOrder(boolean force, boolean citationFirst) throws Exception {
        UUID memoId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO kb_document (id, category_id, source_type, status, title)
                VALUES (:id, :category, 'MEMO', 'READY', '并发引用回归专用标题')
                """).param("id", memoId).param("category", UUID.fromString(categoryId)).update();
        jdbc.sql("INSERT INTO kb_memo (document_id, content) VALUES (:id, '并发引用回归专用正文')")
                .param("id", memoId).update();
        UUID messageId = UUID.randomUUID();
        Runnable save = () -> chatMessageStore.saveCompleteAnswer(messageId, UUID.fromString(sessionId), null,
                "旧回答正文", "mock-chat", null, List.of(new RetrievedChunk(UUID.randomUUID(), memoId,
                        "并发引用回归专用标题", "M4测试库", 0, "", "并发引用回归专用正文",
                        1, 0.9f, SourceType.MEMO, Instant.now())));
        Runnable remove = () -> removeMemo(memoId.toString(), force);
        runInCommitOrder(citationFirst ? save : remove, citationFirst ? remove : save, false);
        assertThat(jdbc.sql("SELECT content FROM chat_citation WHERE message_id = :id")
                .param("id", messageId).query(String.class).single()).isEmpty();
        assertThat(jdbc.sql("SELECT document_title FROM chat_citation WHERE message_id = :id")
                .param("id", messageId).query(String.class).single()).isEqualTo("已删除的备忘");
        assertThat(jdbc.sql("SELECT content FROM chat_message WHERE id = :id")
                .param("id", messageId).query(String.class).single()).isEqualTo("旧回答正文");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void categoryDeleteAndMemoCreation_areSerializedInEitherOrder(boolean createFirst) throws Exception {
        var createdId = new java.util.concurrent.atomic.AtomicReference<UUID>();
        Runnable remove = () -> removeMemo(null, true);
        Runnable create = () -> {
            try {
                var response = mockMvc.perform(post("/api/v1/memos").with(nextIp())
                                .contentType("application/json")
                                .content("""
                                        {"categoryId":"%s","content":"体检并发新增备忘"}
                                        """.formatted(categoryId)))
                        .andExpect(status().is(createFirst ? 201 : 404))
                        .andReturn();
                if (createFirst) {
                    createdId.set(UUID.fromString(JSON.readTree(response.getResponse().getContentAsString())
                            .path("data").path("id").asString()));
                }
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        };
        runInCommitOrder(createFirst ? create : remove, createFirst ? remove : create, !createFirst);
        assertThat(jdbc.sql("SELECT 1 FROM kb_category WHERE id = :id")
                .param("id", UUID.fromString(categoryId)).query(Integer.class).optional()).isEmpty();
        if (createFirst) {
            assertThat(jdbc.sql("SELECT 1 FROM kb_deleted_memo WHERE document_id = :id")
                    .param("id", createdId.get()).query(Integer.class).optional()).contains(1);
        }
    }

    private void removeMemo(String memoId, boolean force) {
        String path = force ? "/api/v1/categories/" + categoryId + "?force=true" : "/api/v1/memos/" + memoId;
        try {
            mockMvc.perform(delete(path)
                .param("confirmation", force ? impactToken("/api/v1/categories/" + categoryId) : "")
                .with(nextIp())).andExpect(status().isOk());
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void runInCommitOrder(Runnable first, Runnable second, boolean secondRollsBack) throws Exception {
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        var contenderPid = new java.util.concurrent.CompletableFuture<Integer>();
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var contender = transaction.execute(owner -> {
                first.run();
                var pending = executor.submit(() -> transaction.executeWithoutResult(status -> {
                    contenderPid.complete(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
                    second.run();
                    if (secondRollsBack) {
                        assertThat(status.isRollbackOnly()).isTrue();
                        status.setRollbackOnly();
                    }
                }));
                awaitPostgresLock(contenderPid, pending);
                return pending;
            });
            contender.get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    private void awaitPostgresLock(java.util.concurrent.CompletableFuture<Integer> contenderPid,
            java.util.concurrent.Future<?> pending) {
        try {
            int pid = contenderPid.get(5, java.util.concurrent.TimeUnit.SECONDS);
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                if (pending.isDone()) {
                    pending.get();
                    throw new AssertionError("并发事务在持锁事务提交之前已完成");
                }
                if (jdbc.sql("SELECT cardinality(pg_blocking_pids(:pid)) > 0").param("pid", pid)
                        .query(Boolean.class).single()) {
                    return;
                }
                Thread.sleep(20);
            }
            throw new AssertionError("待执行事务没有等待持锁事务");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ex) {
            throw new AssertionError(ex);
        }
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

    private String createMemoInCategory(String content, String targetCategory) throws Exception {
        return createMemo(content, targetCategory, null, null, null);
    }

    private String createMemo(String content, Instant validFrom, Instant validUntil, Instant occurredAt)
            throws Exception {
        return createMemo(content, categoryId, validFrom, validUntil, occurredAt);
    }

    private String createMemo(String content, String targetCategory, Instant validFrom, Instant validUntil,
            Instant occurredAt) throws Exception {
        StringBuilder body = new StringBuilder("{\"content\":\"").append(content)
                .append("\",\"categoryId\":\"").append(targetCategory).append("\"");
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
