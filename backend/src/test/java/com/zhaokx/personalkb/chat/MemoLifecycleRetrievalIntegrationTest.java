package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.chat.support.ChatTestFixturesConfig;
import com.zhaokx.personalkb.document.domain.SourceType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;

/**
 * docs/05 §2.9（评审批次）：清除正文与“编辑期间保住最后已发布版本”在真实检索链路上的回归。
 * 从 MemoRetrievalIntegrationTest 拆出来，避免单文件超过 checkstyle 的 800 行上限。
 */
@org.springframework.context.annotation.Import(ChatTestFixturesConfig.class)
class MemoLifecycleRetrievalIntegrationTest extends ChatIntegrationBase {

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
    void editWhileReembedding_keepsLastPublishedVersion_failureStillSearchable_switchOnPublish() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000 王工");
        awaitReady(memoId);
        UUID id = UUID.fromString(memoId);
        // 模拟“修改事务已提交、后台还没写新切片”：只改文档行/正文与版本/入库代号（不触发异步入队）
        assertThat(jdbc.sql("""
                        UPDATE kb_document SET status = 'PENDING', error_code = NULL, error_message = NULL,
                            title = '体检预约电话 13911111111 李工', processing_attempts = 0,
                            ingest_revision = ingest_revision + 1, version = version + 1, updated_at = now()
                        WHERE id = :id AND source_type = 'MEMO' AND version = 0
                        """).param("id", id).update()).isEqualTo(1);
        jdbc.sql("UPDATE kb_memo SET content = '体检预约电话 13911111111 李工', updated_at = now()"
                        + " WHERE document_id = :id")
                .param("id", id).update();

        // 旧发布切片还在：旧内容仍可检索，新内容还搜不到
        assertThat(jdbc.sql("SELECT count(*) FROM kb_chunk WHERE document_id = :id AND ingest_revision = 0")
                .param("id", id).query(Long.class).single()).isEqualTo(1);
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少"))
                .extracting(RetrievedChunk::content)
                .containsExactly("体检预约电话 13800000000 王工");

        // 向量化失败（状态 FAILED）：旧版本依然可检索
        jdbc.sql("UPDATE kb_document SET status = 'FAILED' WHERE id = :id").param("id", id).update();
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少"))
                .extracting(RetrievedChunk::content)
                .containsExactly("体检预约电话 13800000000 王工");

        // 后台重试成功、原子切换：新内容替换旧切片，旧内容不再命中
        jdbc.sql("UPDATE kb_document SET status = 'PENDING', processing_attempts = 0 WHERE id = :id")
                .param("id", id).update();
        processingService.process(id);
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少"))
                .extracting(RetrievedChunk::content)
                .containsExactly("体检预约电话 13911111111 李工");
        assertThat(jdbc.sql("SELECT count(*) FROM kb_chunk WHERE document_id = :id").param("id", id)
                .query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT published_ingest_revision = ingest_revision FROM kb_document WHERE id = :id")
                .param("id", id).query(Boolean.class).single()).isTrue();
    }

    private String createMemo(String content) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/memos").with(nextIp())
                        .contentType("application/json")
                        .content("{\"content\":\"" + content + "\",\"categoryId\":\"" + categoryId + "\"}"))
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
