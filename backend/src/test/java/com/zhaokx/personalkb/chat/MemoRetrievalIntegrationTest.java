package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.chat.application.ChatRetrievalService;
import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.chat.support.ChatTestFixtures;
import com.zhaokx.personalkb.chat.support.ChatTestFixturesConfig;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RelevantChunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RetrievalQuery;
import com.zhaokx.personalkb.document.domain.SourceType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 17.12.2 备忘检索验收（本批）：保存后可检索、修改/删除/有效期/生效/取代的过滤、
 * 并列按记录时间、备忘限额三种组合、时间解析带结果检索、sources 事件新字段、
 * 引用快照新列、候选充足性（17.12.2 第 17 条）。
 * 测试不靠等：时间用 SQL 拨（直接 UPDATE 时间列），入库用 10 秒轮询。
 */
@org.springframework.context.annotation.Import(ChatTestFixturesConfig.class)
class MemoRetrievalIntegrationTest extends ChatIntegrationBase {

    @Autowired
    private com.zhaokx.personalkb.chat.application.ChatRetrievalService retrievalService;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private com.zhaokx.personalkb.llm.EmbeddingGateway embeddingGateway;

    @Autowired
    private com.zhaokx.personalkb.document.domain.ChunkRepository chunkRepository;

    private double[] queryVector(String question) {
        return embeddingGateway.embed(java.util.List.of(question)).vectors().getFirst();
    }

    // ---------- 17.12.2 #1：保存一条备忘 → 能在对话检索里取到 ----------

    @Test
    void savedMemo_becomesSearchable() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000 王工", categoryId, null, null);
        awaitReady(memoId);
        List<RetrievedChunk> sources = retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(sources).extracting(RetrievedChunk::documentId)
                .containsExactly(UUID.fromString(memoId));
        assertThat(sources.getFirst().sourceType()).isEqualTo(SourceType.MEMO);
        assertThat(sources.getFirst().recordedAt()).isNotNull();
    }

    // ---------- #2：修改以后旧内容搜不到、新内容搜得到 ----------

    @Test
    void updatedMemo_oldContentGone_newContentFound() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000", categoryId, null, null);
        awaitReady(memoId);
        mockMvc.perform(put("/api/v1/memos/" + memoId)
                        .with(nextIp())
                        .contentType("application/json")
                        .content(putBody("体检预约电话 13911111111 李工", 0)))
                .andExpect(status().isOk());
        awaitReady(memoId);
        List<RetrievedChunk> sources = retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(sources).extracting(RetrievedChunk::content)
                .containsExactly("体检预约电话 13911111111 李工");
    }

    // ---------- #3：删除以后搜不到 ----------

    @Test
    void deletedMemo_notFound() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000", categoryId, null, null);
        awaitReady(memoId);
        mockMvc.perform(delete("/api/v1/memos/" + memoId).with(nextIp()))
                .andExpect(status().isOk());
        List<RetrievedChunk> sources = retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(sources).isEmpty();
    }

    // ---------- #4/#10/#11：过期/未生效/被取代的搜不到，到点/撤销后搜得到 ----------

    @Test
    void invalidMemos_filtered_validAgainAfterChange() throws Exception {
        Instant now = Instant.now();
        String expired = createMemo("体检预约电话 13800000000", categoryId,
                now.minusSeconds(86400 * 2), now.minusSeconds(86400));
        String notStarted = createMemo("体检预约电话 13800000000", categoryId,
                now.plusSeconds(86400), now.plusSeconds(86400 * 2));
        String oldMemo = createMemo("体检预约电话 13700000000 旧号码", categoryId, null, null);
        String newMemo = createMemo("体检预约电话 13800000000 新号码", categoryId, null, null);
        awaitReady(expired);
        awaitReady(notStarted);
        awaitReady(oldMemo);
        awaitReady(newMemo);
        // docs/05 §2.2：取代目标必须已入库并可检索
        supersede(oldMemo, newMemo);

        List<RetrievedChunk> sources = retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(sources).extracting(RetrievedChunk::documentId)
                .containsExactly(UUID.fromString(newMemo));

        // 撤销取代 → 两条都有效（并列按记录时间新的在前）
        mockMvc.perform(delete("/api/v1/memos/" + oldMemo + "/supersede").with(nextIp()))
                .andExpect(status().isOk());
        sources = retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(sources).extracting(RetrievedChunk::documentId)
                .containsExactly(UUID.fromString(newMemo), UUID.fromString(oldMemo));

        // 到了生效时间（SQL 拨时间；同步已发布元数据）→ 能搜到
        jdbc.sql("UPDATE kb_memo SET valid_from = now() - interval '1 hour' WHERE document_id = :id")
                .param("id", UUID.fromString(notStarted)).update();
        jdbc.sql("UPDATE kb_document SET published_memo_valid_from = now() - interval '1 hour'"
                + " WHERE id = :id").param("id", UUID.fromString(notStarted)).update();
        sources = retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(sources).extracting(RetrievedChunk::documentId)
                .contains(UUID.fromString(newMemo), UUID.fromString(notStarted));
    }

    // ---------- #12：“从下周起换成李工” ----------

    @Test
    void validFromHandover_oldBefore_newAfter_neverBoth() throws Exception {
        String oldMemo = createMemo("下周体检联系人王工 13700000000", categoryId, null,
                Instant.now().plusSeconds(86400 * 7));
        String newMemo = createMemo("下周体检联系人李工 13800000000", categoryId,
                Instant.now().plusSeconds(86400 * 7), null);
        awaitReady(oldMemo);
        awaitReady(newMemo);
        // 下周之前：旧的能搜到，新的搜不到，没有两条都在的时候
        List<RetrievedChunk> before = retrieve(List.of(categoryId), "体检联系人是谁");
        assertThat(before).extracting(RetrievedChunk::documentId)
                .containsExactly(UUID.fromString(oldMemo));
        // 把时间拨到下周之后（valid_until 过去、valid_from 过去；同步已发布元数据）
        jdbc.sql("UPDATE kb_memo SET valid_until = now() - interval '1 hour',"
                + " updated_at = now() WHERE document_id = :id")
                .param("id", UUID.fromString(oldMemo)).update();
        jdbc.sql("UPDATE kb_document SET published_memo_valid_until = now() - interval '1 hour'"
                + " WHERE id = :id").param("id", UUID.fromString(oldMemo)).update();
        jdbc.sql("UPDATE kb_memo SET valid_from = now() - interval '1 hour',"
                + " updated_at = now() WHERE document_id = :id")
                .param("id", UUID.fromString(newMemo)).update();
        jdbc.sql("UPDATE kb_document SET published_memo_valid_from = now() - interval '1 hour'"
                + " WHERE id = :id").param("id", UUID.fromString(newMemo)).update();
        List<RetrievedChunk> after = retrieve(List.of(categoryId), "体检联系人是谁");
        assertThat(after).extracting(RetrievedChunk::documentId)
                .containsExactly(UUID.fromString(newMemo));
    }

    // ---------- docs/05 §2.6：两端向量模型对齐，不兼容模型隔离候选 ----------

    @Test
    void retrieval_isolatesChunksWrittenByAnotherEmbeddingModel() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000", categoryId, null, null);
        awaitReady(memoId);
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少"))
                .extracting(RetrievedChunk::documentId)
                .containsExactly(UUID.fromString(memoId));
        // 模拟历史模型写入的切片：查询向量来自 mock-embedding，旧模型切片必须被隔离而不是混进结果
        jdbc.sql("UPDATE kb_chunk SET embedding_model = 'legacy-embedding' WHERE document_id = :id")
                .param("id", UUID.fromString(memoId)).update();
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少")).isEmpty();
    }

    // ---------- docs/05 §3：去重移到最终 topK 之前 ----------

    /**
     * 重复候选占满 topK 时，后续有效来源仍能进来：6 条内容完全相同的备忘（同一向量轴）
     * 先占住候选前列，第 7 条不同内容、同样有效的备忘排在后面。旧实现 SQL 先 LIMIT 5，
     * 去重后只剩 1 条；新实现先返回候选、去重后再取 topK，第 7 条能补进结果。
     */
    @Test
    void duplicateCandidates_dedupBeforeTopK_laterValidSourceStillEnters() throws Exception {
        for (int i = 0; i < 6; i++) {
            String duplicateId = createMemo("体检预约电话 13800000000", categoryId, null, null);
            awaitReady(duplicateId);
        }
        String laterId = createMemo("体检预约电话 13911111111", categoryId, null, null);
        awaitReady(laterId);

        List<RetrievedChunk> sources = retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(sources).extracting(RetrievedChunk::content)
                .contains("体检预约电话 13911111111");
        // 6 条重复内容只留 1 条，后续那条不同内容的有效来源仍进入最终结果
        assertThat(sources).hasSize(2);
        assertThat(sources.stream().filter(source -> source.content().equals("体检预约电话 13800000000")).count())
                .isEqualTo(1);
    }

    // ---------- docs/05 §8：事件时间与记录/有效时间三分，老数据空值不混入 ----------

    @Test
    void eventTimeQuery_usesOccurredAt_notValidInterval_andExcludesNull() throws Exception {
        Instant oldValidFrom = Instant.parse("2024-01-01T00:00:00Z");
        Instant oldValidUntil = Instant.parse("2025-01-01T00:00:00Z");
        String eventMemo = createMemo("体检预约发生在十二月十日", categoryId, oldValidFrom, oldValidUntil,
                Instant.parse("2026-12-10T02:00:00Z"));
        String otherEvent = createMemo("体检预约发生在十二月十一日", categoryId, null, null,
                Instant.parse("2026-12-11T02:00:00Z"));
        String unknownEvent = createMemo("体检预约没有事件时间", categoryId, null, null);
        awaitReady(eventMemo);
        awaitReady(otherEvent);
        awaitReady(unknownEvent);

        try {
            // 事件时间点：只按 occurred_at 匹配，业务有效期已过（2024）也能被事件查询命中
            chatGateway.timeParseAnswer.set("{\"type\":\"point\",\"at\":\"2026-12-10\",\"field\":\"event\"}");
            List<RetrievedChunk> eventPoint = retrieve(List.of(categoryId), "12 月 10 日体检发生了什么");
            assertThat(eventPoint).extracting(RetrievedChunk::documentId)
                    .containsExactly(UUID.fromString(eventMemo));
            assertThat(eventPoint.getFirst().occurredAt()).isNotNull();

            // 同一时间点按业务有效时间查：事件备忘已过期，不能混进来
            chatGateway.timeParseAnswer.set("{\"type\":\"point\",\"at\":\"2026-12-10\",\"field\":\"valid\"}");
            List<RetrievedChunk> validPoint = retrieve(List.of(categoryId), "12 月 10 日体检发生了什么");
            assertThat(validPoint).extracting(RetrievedChunk::documentId)
                    .doesNotContain(UUID.fromString(eventMemo));

            // 事件范围：命中两条有事件时间的，老数据 occurred_at 为空不混入
            chatGateway.timeParseAnswer.set(
                    "{\"type\":\"range\",\"from\":\"2026-12-10\",\"to\":\"2026-12-12\",\"field\":\"event\"}");
            List<RetrievedChunk> eventRange = retrieve(List.of(categoryId), "12 月体检发生了什么");
            assertThat(eventRange).extracting(RetrievedChunk::documentId)
                    .containsExactlyInAnyOrder(UUID.fromString(eventMemo), UUID.fromString(otherEvent))
                    .doesNotContain(UUID.fromString(unknownEvent));
        } finally {
            chatGateway.timeParseAnswer.set(null);
        }
    }

    /**
     * docs/05 §8（评审批次）：事件查询时普通文档不能借 `source_type <> 'MEMO'` 绕过 occurred_at 过滤，
     * 未知事件时间（occurred_at 为空）也不占事件候选配额——候选上限 1 时仍须留给真正的事件备忘。
     */
    @Test
    void eventQuery_excludesNormalDocuments_unknownEventDoesNotTakeCandidateSlot() throws Exception {
        String eventMemo = createMemo("体检预约发生在十二月十日", categoryId, null, null,
                Instant.parse("2026-12-10T02:00:00Z"));
        awaitReady(eventMemo);
        // 让事件备忘的记录时间更旧：若普通文档绕过事件过滤，记录时间更新的它会先占掉候选上限 1
        jdbc.sql("UPDATE kb_document SET created_at = now() - interval '1 day' WHERE id = :id")
                .param("id", UUID.fromString(eventMemo)).update();
        UUID normalDoc = ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "体检手册",
                new String[][] {{ChatTestFixtures.KEYWORD_MEDICAL, "体检项目包括血常规与胸片。"}});
        String unknownEvent = createMemo("体检预约没有事件时间", categoryId, null, null);
        awaitReady(unknownEvent);

        List<RelevantChunk> rows = chunkRepository.searchRelevant(new RetrievalQuery(
                List.of(UUID.fromString(categoryId)), queryVector("体检预约电话是多少"),
                1, 0.5, 0.5, null,
                Instant.parse("2026-12-10T03:00:00Z"), Instant.parse("2026-12-10T03:00:00Z"),
                null, null, 5, null, null, false, null,
                Instant.parse("2026-12-10T00:00:00Z"), Instant.parse("2026-12-11T00:00:00Z")));
        assertThat(rows).extracting(row -> row.chunk().documentId())
                .containsExactly(UUID.fromString(eventMemo))
                .doesNotContain(normalDoc, UUID.fromString(unknownEvent));
    }

    // ---------- docs/05 §8：旧回答里引用过、后来失效的事实不能再作为当前证据 ----------

    @Test
    void invalidatedFact_fromOldAnswer_notReusedAsCurrentEvidence() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000", categoryId, null, null);
        awaitReady(memoId);
        UUID factId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO kb_memo_fact (id, document_id, category_id, subject_key, attribute_key,
                    value_type, value_text, valid_from, status)
                VALUES (:id, :documentId, :categoryId, '项目甲', '值班电话', 'PHONE', '13800000000',
                    now() - interval '1 hour', 'CONFIRMED')
                """)
                .param("id", factId)
                .param("documentId", UUID.fromString(memoId))
                .param("categoryId", UUID.fromString(categoryId))
                .update();
        // 旧回答引用过这条事实，引用快照落库
        chatGateway.mainAnswer.set("值班电话是 13800000000[1]");
        askAndCollect("体检预约电话是多少");
        assertThat(jdbc.sql("SELECT count(*) FROM chat_citation WHERE document_id = :id")
                .param("id", UUID.fromString(memoId)).query(Long.class).single()).isEqualTo(1);
        assertThat(retrieve(List.of(categoryId), "体检预约电话是多少").getFirst().facts()).hasSize(1);

        // 事实后来被显式撤销：旧回答快照保留，但当前检索不再把它当证据
        jdbc.sql("UPDATE kb_memo_fact SET status = 'RETRACTED', valid_until = now() WHERE id = :id")
                .param("id", factId).update();
        List<RetrievedChunk> current = retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(current).hasSize(1);
        assertThat(current.getFirst().facts()).isEmpty();
        // 历史引用快照是回答时冻结的，不被撤销事实改写
        assertThat(jdbc.sql("SELECT count(*) FROM chat_citation WHERE document_id = :id")
                .param("id", UUID.fromString(memoId)).query(Long.class).single()).isEqualTo(1);
    }

    // ---------- #13：相似度并列的两条，记录时间新的在前 ----------

    @Test
    void tiedSimilarity_newerRecordedFirst() throws Exception {
        String older = createMemo("体检预约电话 13800000000", categoryId, null, null);
        String newer = createMemo("体检预约电话 13911111111", categoryId, null, null);
        awaitReady(older);
        awaitReady(newer);
        // 拨时间：older 记录时间拨到一天前；两者内容不同（不会被去重），相似度都是 1.0
        jdbc.sql("UPDATE kb_document SET created_at = now() - interval '1 day' WHERE id = :id")
                .param("id", UUID.fromString(older)).update();
        List<RetrievedChunk> sources = retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(sources).extracting(RetrievedChunk::documentId)
                .containsExactly(UUID.fromString(newer), UUID.fromString(older));
    }

    // ---------- 17.6.4 备忘限额的三种组合（N=2） ----------

    @Test
    void memoQuota_capsOnlyWhenDocumentsExist() throws Exception {
        String docCategoryId = createCategory("限额有文档库");
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(docCategoryId), "体检手册",
                new String[][] {{ChatTestFixtures.KEYWORD_MEDICAL, "体检项目包括血常规与胸片。"}});
        for (int i = 0; i < 4; i++) {
            String memoId = createMemo("体检预约电话 1380000" + i, categoryId, null, null);
            awaitReady(memoId);
        }
        // 直接按 17.6.2 的参数形状调检索（memoMax=2），不经配置（配置语义见 effectiveMemoMax 单元断言）；
        // docs/05 §8 起配额在去重之后消耗，所以这里也走 dedupForTopK
        List<RelevantChunk> mixed = chunkRepository.searchRelevant(new RetrievalQuery(
                List.of(UUID.fromString(categoryId), UUID.fromString(docCategoryId)),
                queryVector("体检项目"), 20, 0.5, 0.5, 2, Instant.now(), Instant.now(), null, null, 5));
        List<RetrievedChunk> capped = ChatRetrievalService.dedupForTopK(
                mixed, java.util.Map.of(), 5, 2, mixed.getFirst().hasDocuments());
        long memoCount = capped.stream().filter(r -> r.sourceType() == SourceType.MEMO).count();
        long docCount = capped.stream().filter(r -> r.sourceType() == SourceType.WEB).count();
        assertThat(memoCount).isEqualTo(2);
        assertThat(docCount).isEqualTo(1);
        // 组合 2：只选备忘库（没有文档）→ 不限
        List<RelevantChunk> memoOnly = chunkRepository.searchRelevant(new RetrievalQuery(
                List.of(UUID.fromString(categoryId)),
                queryVector("体检项目"), 10, 0.5, 0.5, 2, Instant.now(), Instant.now(), null, null, 5));
        assertThat(ChatRetrievalService.dedupForTopK(
                memoOnly, java.util.Map.of(), 5, 2, memoOnly.getFirst().hasDocuments())
                .stream().filter(r -> r.sourceType() == SourceType.MEMO)).hasSize(4);
        // 组合 3：备忘库 + 没有文档的库 → 不限（因为没有文档需要保护）
        String emptyCategory = createCategory("限额空库");
        List<RelevantChunk> memoPlusEmpty = chunkRepository.searchRelevant(new RetrievalQuery(
                List.of(UUID.fromString(categoryId), UUID.fromString(emptyCategory)),
                queryVector("体检项目"), 20, 0.5, 0.5, 2, Instant.now(), Instant.now(), null, null, 5));
        assertThat(ChatRetrievalService.dedupForTopK(
                memoPlusEmpty, java.util.Map.of(), 5, 2, memoPlusEmpty.getFirst().hasDocuments())
                .stream().filter(r -> r.sourceType() == SourceType.MEMO)).hasSize(4);
    }

    // ---------- 备忘限额切分所依赖的窗口排序（2026-12-10 评审批次 F2） ----------

    /** 直接播种一条 READY 的备忘（文档行+备忘行+切片行，向量取「体检」轴，绕过接口，编号与记录时间写死）。 */
    private void seedMemoWithChunk(String documentId, String categoryId, String content, Instant recordedAt) {
        jdbc.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status, created_at, char_count, chunk_count)
                VALUES (?::uuid, ?::uuid, 'MEMO', ?, 'READY', ?, 100, 1)
                """)
                .param(documentId)
                .param(UUID.fromString(categoryId))
                .param(content)
                .param(java.sql.Timestamp.from(recordedAt))
                .update();
        jdbc.sql("INSERT INTO kb_memo (document_id, content) VALUES (?::uuid, ?)")
                .param(documentId).param(content).update();
        // 1024 维全零、只在「体检」轴（轴 1）取 1，与 ChatTestFixtures 的关键词轴一致
        StringBuilder vector = new StringBuilder("[");
        for (int i = 0; i < ChatTestFixtures.DIMENSIONS; i++) {
            if (i > 0) {
                vector.append(',');
            }
            vector.append(i == 1 ? 1 : 0);
        }
        vector.append(']');
        jdbc.sql("""
                INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path, content,
                    char_count, embedding, embedding_model)
                VALUES (?::uuid, ?::uuid, ?::uuid, 0, '', ?, ?, CAST(? AS vector), 'stub-embedding')
                """)
                .param(documentId)
                .param(documentId)
                .param(UUID.fromString(categoryId))
                .param(content)
                .param(content.length())
                .param(vector.toString())
                .update();
    }

    /**
     * docs/05 §8：备忘配额在去重之后消耗——两条内容相同的备忘只占一个名额，
     * 另一条不同内容的有效备忘仍能在配额内进入（旧实现先按窗口排名切配额，重复条目会白占名额）。
     */
    @Test
    void memoQuota_consumedAfterDedup_duplicatesDoNotTakeSlots() throws Exception {
        String docCategoryId = createCategory("配额去重库");
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(docCategoryId), "体检手册",
                new String[][] {{ChatTestFixtures.KEYWORD_MEDICAL, "体检项目包括血常规与胸片。"}});
        Instant now = Instant.now();
        seedMemoWithChunk("00000000-0000-0000-0000-00000000ee01", categoryId,
                "体检预约电话 13800000000", now.minusSeconds(10));
        seedMemoWithChunk("00000000-0000-0000-0000-00000000ee02", categoryId,
                "体检预约电话 13800000000", now.minusSeconds(20));
        seedMemoWithChunk("00000000-0000-0000-0000-00000000ee03", categoryId,
                "体检预约电话 13911111111", now.minusSeconds(30));

        List<RelevantChunk> rows = chunkRepository.searchRelevant(new RetrievalQuery(
                List.of(UUID.fromString(categoryId), UUID.fromString(docCategoryId)),
                queryVector("体检项目"), 20, 0.5, 0.5, 2, now, now, null, null, 5));
        assertThat(rows.getFirst().hasDocuments()).isTrue();

        List<RetrievedChunk> quotaTwo = ChatRetrievalService.dedupForTopK(rows, java.util.Map.of(), 5, 2, true);
        assertThat(quotaTwo).filteredOn(chunk -> chunk.sourceType() == SourceType.MEMO)
                .extracting(RetrievedChunk::content)
                .containsExactlyInAnyOrder("体检预约电话 13800000000", "体检预约电话 13911111111");

        List<RetrievedChunk> quotaOne = ChatRetrievalService.dedupForTopK(rows, java.util.Map.of(), 5, 1, true);
        assertThat(quotaOne).filteredOn(chunk -> chunk.sourceType() == SourceType.MEMO).hasSize(1);
    }

    /**
     * 17.6.4 限额切分在边界上靠 kept CTE 窗口函数的排序（similarity DESC, recorded_at DESC, id ASC）
     * 决定留下哪几条：直接对着检索语句验「相似度并列时限额边界上留下记录时间新的那条」，并把
     * 「选中的知识库里有文档时备忘最多 N 条、没有文档时不限」两条规则连同先后关系一起断言
     * （限额三种组合本身由 memoQuota_capsOnlyWhenDocumentsExist 盖住，这里不重复）。
     * 编号写死的直接播种：记录时间新的 newer 切片编号取得更大（…ff02 > …ff01），于是「窗口排序
     * 丢 recorded_at、按切片 id 升序」的变异会把 rank 1 确定性地判给旧的那条——新测试拦得住，
     * 不靠随机编号的运气。
     */
    @Test
    void memoQuotaBoundary_tiedSimilarity_keepsNewerRecorded() throws Exception {
        String docCategoryId = createCategory("限额并列库");
        UUID docId = ChatTestFixtures.seedDocument(jdbc, UUID.fromString(docCategoryId), "体检手册",
                new String[][] {{ChatTestFixtures.KEYWORD_MEDICAL, "体检项目包括血常规与胸片。"}});
        Instant asOf = Instant.now();
        seedMemoWithChunk("00000000-0000-0000-0000-00000000ff01", categoryId,
                "体检预约电话 13800000000", asOf.minusSeconds(3600));
        seedMemoWithChunk("00000000-0000-0000-0000-00000000ff02", categoryId,
                "体检预约电话 13911111111", asOf);

        // 规则一 + 先后关系：选中的库里有文档 → 限额生效，限额 1 在并列边界上留下记录时间新的 newer，
        // 旧的那条被切掉；文档切片不受限额影响照常返回（sim 同为 1.0，记录时间居中，排在 newer 之后）
        List<RelevantChunk> mixed = chunkRepository.searchRelevant(new RetrievalQuery(
                List.of(UUID.fromString(categoryId), UUID.fromString(docCategoryId)),
                queryVector("体检项目"), 20, 0.5, 0.5, 1, asOf, asOf, null, null, 5));
        List<RetrievedChunk> capped = ChatRetrievalService.dedupForTopK(
                mixed, java.util.Map.of(), 5, 1, mixed.getFirst().hasDocuments());
        assertThat(capped).extracting(RetrievedChunk::documentId)
                .containsExactly(UUID.fromString("00000000-0000-0000-0000-00000000ff02"), docId);

        // 规则二 + 先后关系：只选备忘库（没有文档）→ 不限，两条并列备忘都在，记录时间新的在前
        List<RelevantChunk> memoOnly = chunkRepository.searchRelevant(new RetrievalQuery(
                List.of(UUID.fromString(categoryId)),
                queryVector("体检项目"), 20, 0.5, 0.5, 1, asOf, asOf, null, null, 5));
        assertThat(ChatRetrievalService.dedupForTopK(
                memoOnly, java.util.Map.of(), 5, 1, memoOnly.getFirst().hasDocuments()))
                .extracting(RetrievedChunk::documentId)
                .containsExactly(UUID.fromString("00000000-0000-0000-0000-00000000ff02"),
                        UUID.fromString("00000000-0000-0000-0000-00000000ff01"));
    }

    // ---------- #16：不带时间词的问题不调模型；解析失败照常检索 ----------

    @Test
    void timeParse_callCounting_andFailureFallback() throws Exception {
        String memoId2 = createMemo("体检预约电话 13800000000", categoryId, null, null);
        awaitReady(memoId2);
        // 不带时间词 → 不多调模型
        chatGateway.calls.clear();
        retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(chatGateway.calls).isEmpty();
        // 带时间词 → 恰好一次时间解析调用（默认脚本应答=回显问题，非法 JSON → 当作没有时间意图）
        chatGateway.calls.clear();
        retrieve(List.of(categoryId), "上周记了什么体检的事");
        assertThat(chatGateway.calls).hasSize(1);
        assertThat(com.zhaokx.personalkb.chat.support.ScriptedChatGateway
                .isTimeParseCall(chatGateway.calls.getFirst())).isTrue();
        // 解析失败照常检索：结果与不带时间词完全一样
        List<RetrievedChunk> afterFailedParse = retrieve(List.of(categoryId), "上周记了什么体检的事");
        assertThat(afterFailedParse).extracting(RetrievedChunk::documentId)
                .containsExactly(UUID.fromString(memoId2));
    }

    // ---------- 时间范围：备忘按记录时间、文档按入库时间 ----------

    @Test
    void timeRange_filtersByRecordedIngestTime() throws Exception {
        String memoId = createMemo("体检预约在下周", categoryId, null, null);
        awaitReady(memoId);
        jdbc.sql("UPDATE kb_document SET created_at = now() - interval '3 days' WHERE id = :id")
                .param("id", UUID.fromString(memoId)).update();
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "体检手册",
                new String[][] {{ChatTestFixtures.KEYWORD_MEDICAL, "体检项目包括血常规。"}});
        // 范围 [5 天前, 2 天前)：罩住备忘（记录时间 3 天前），不罩住文档（入库时间现在）
        String from = java.time.LocalDate.now().minusDays(5).toString();
        String to = java.time.LocalDate.now().minusDays(2).toString();
        chatGateway.timeParseAnswer.set("{\"type\":\"range\",\"from\":\"" + from + "\",\"to\":\"" + to + "\"}");
        try {
            List<RetrievedChunk> sources = retrieve(List.of(categoryId), "上周记了什么体检的事");
            assertThat(sources).extracting(RetrievedChunk::documentId)
                    .containsExactly(UUID.fromString(memoId));
        } finally {
            chatGateway.timeParseAnswer.set(null);
        }
    }

    // ---------- 只给日期的时间点：那天全天有效（2026-12-10 项目经理追加规则，16.9 追加行） ----------

    @Test
    void dateOnlyTimePoint_validUntilSameDay_countsValid() throws Exception {
        // 有效期至 D 日 23:59:59（北京时间）：问「D 号那天」有效；问「D+1 号那天」已过期
        java.time.LocalDate d = java.time.LocalDate.now();
        java.time.ZoneId beijing = java.time.ZoneId.of("Asia/Shanghai");
        String memoId = createMemo("体检预约电话 13800138000", categoryId, null,
                d.atTime(23, 59, 59).atZone(beijing).toInstant());
        awaitReady(memoId);
        chatGateway.timeParseAnswer.set("{\"type\":\"point\",\"at\":\"" + d + "\"}");
        try {
            List<RetrievedChunk> onD = retrieve(List.of(categoryId), "那天体检的电话是多少");
            assertThat(onD).extracting(RetrievedChunk::documentId).containsExactly(UUID.fromString(memoId));
        } finally {
            chatGateway.timeParseAnswer.set(null);
        }
        chatGateway.timeParseAnswer.set("{\"type\":\"point\",\"at\":\"" + d.plusDays(1) + "\"}");
        try {
            List<RetrievedChunk> onD1 = retrieve(List.of(categoryId), "那天体检的电话是多少");
            assertThat(onD1).isEmpty();
        } finally {
            chatGateway.timeParseAnswer.set(null);
        }
    }

    @Test
    void dateOnlyTimePoint_recordedAndValidFrom_dayBoundaries() throws Exception {
        // 记录时间是 D 日：问「D 号那天」查得到，问「D-1 号那天」查不到；
        // 生效时间是 D 日 00:00（记录在 D-1）：同样 D 查得到、D-1 查不到
        java.time.LocalDate d = java.time.LocalDate.now();
        java.time.ZoneId beijing = java.time.ZoneId.of("Asia/Shanghai");
        String recordedOnD = createMemo("体检预约电话 13800001111", categoryId, null, null);
        awaitReady(recordedOnD);
        jdbc.sql("UPDATE kb_document SET created_at = :ts WHERE id = :id")
                .param("ts", java.sql.Timestamp.from(d.atTime(8, 0).atZone(beijing).toInstant()))
                .param("id", UUID.fromString(recordedOnD)).update();
        String effectiveOnD = createMemo("体检预约电话 13800002222", categoryId,
                d.atStartOfDay(beijing).toInstant(), null);
        awaitReady(effectiveOnD);
        jdbc.sql("UPDATE kb_document SET created_at = :ts WHERE id = :id")
                .param("ts", java.sql.Timestamp.from(d.minusDays(1).atTime(8, 0).atZone(beijing).toInstant()))
                .param("id", UUID.fromString(effectiveOnD)).update();

        chatGateway.timeParseAnswer.set("{\"type\":\"point\",\"at\":\"" + d + "\"}");
        try {
            List<RetrievedChunk> onD = retrieve(List.of(categoryId), "那天体检的电话是多少");
            assertThat(onD).extracting(RetrievedChunk::documentId).containsExactlyInAnyOrder(
                    UUID.fromString(recordedOnD), UUID.fromString(effectiveOnD));
        } finally {
            chatGateway.timeParseAnswer.set(null);
        }
        chatGateway.timeParseAnswer.set("{\"type\":\"point\",\"at\":\"" + d.minusDays(1) + "\"}");
        try {
            List<RetrievedChunk> onDm1 = retrieve(List.of(categoryId), "那天体检的电话是多少");
            assertThat(onDm1).isEmpty();
        } finally {
            chatGateway.timeParseAnswer.set(null);
        }
    }

    @Test
    void timeOfDayPoint_exactValidUntilBoundary_unchanged() throws Exception {
        // 带时刻的时间点行为不变（17.3 边界）：有效期至 D 日 23:59:59，问 23:59:59 那一刻已过期、23:58:59 仍有效
        java.time.LocalDate d = java.time.LocalDate.now();
        java.time.ZoneId beijing = java.time.ZoneId.of("Asia/Shanghai");
        Instant boundary = d.atTime(23, 59, 59).atZone(beijing).toInstant();
        String memoId = createMemo("体检预约电话 13800003333", categoryId, null, boundary);
        awaitReady(memoId);
        double[] vector = queryVector("那天体检的电话是多少");
        List<UUID> ids = List.of(UUID.fromString(categoryId));
        List<RelevantChunk> atBoundary = chunkRepository.searchRelevant(new RetrievalQuery(
                ids, vector, 10, 0.5, 0.5, null, boundary, boundary, null, null, 5));
        assertThat(atBoundary).isEmpty();
        List<RelevantChunk> justBefore = chunkRepository.searchRelevant(new RetrievalQuery(
                ids, vector, 10, 0.5, 0.5, null, boundary.minusSeconds(1), boundary.minusSeconds(1), null, null, 5));
        assertThat(justBefore).extracting(r -> r.chunk().documentId())
                .containsExactly(UUID.fromString(memoId));
    }

    // ---------- sources 事件与引用快照的新字段 ----------

    @Test
    void sourcesEvent_carriesSourceTypeRecordedAtAndTimeFilter() throws Exception {
        String memoId = createMemo("体检预约电话 13800000000", categoryId, null, null);
        awaitReady(memoId);
        // 把备忘的记录时间拨到 3 天前（落在下面的范围里）
        jdbc.sql("UPDATE kb_document SET created_at = now() - interval '3 days' WHERE id = :id")
                .param("id", UUID.fromString(memoId)).update();
        String from = java.time.LocalDate.now().minusDays(5).toString();
        String to = java.time.LocalDate.now().minusDays(2).toString();
        chatGateway.timeParseAnswer.set("{\"type\":\"range\",\"from\":\"" + from + "\",\"to\":\"" + to + "\"}");
        try {
            String body = askAndCollect("上周记了什么体检的事");
            List<SseEvent> events = parseEvents(body);
            SseEvent sources = events.getFirst();
            assertThat(sources.name()).isEqualTo("sources");
            assertThat(jsonPath(sources.data(), "$.sources[0].sourceType")).isEqualTo("MEMO");
            assertThat(jsonPath(sources.data(), "$.sources[0].recordedAt")).isNotNull();
            assertThat(jsonPath(sources.data(), "$.timeFilter.type")).isEqualTo("range");
            String citation = jdbc.sql(
                    "SELECT source_type FROM chat_citation WHERE document_id = ?::uuid")
                    .param(memoId).query(String.class).single();
            assertThat(citation).isEqualTo("MEMO");
            java.sql.Timestamp recordedAt = jdbc.sql(
                    "SELECT recorded_at FROM chat_citation WHERE document_id = ?::uuid")
                    .param(memoId).query(java.sql.Timestamp.class).single();
            assertThat(recordedAt).isNotNull();
        } finally {
            chatGateway.timeParseAnswer.set(null);
        }
    }

    // ---------- 17.12.2 #17：带上有效性条件后候选够不够（60 条无效备忘排在前列） ----------

    @Test
    void candidateSufficiency_withDozensInvalidMemosAhead() throws Exception {
        String validMemo = createMemo("体检预约电话 13800000000", categoryId, null, null);
        awaitReady(validMemo);
        jdbc.sql("UPDATE kb_document SET created_at = now() - interval '1 day' WHERE id = :id")
                .param("id", UUID.fromString(validMemo)).update();
        for (int i = 0; i < 60; i++) {
            String expired = createMemo("体检预约电话 1350000" + String.format("%02d", i), categoryId,
                    Instant.now().minusSeconds(86400 * 2), Instant.now().minusSeconds(86400));
            awaitReady(expired);
            jdbc.sql("UPDATE kb_document SET created_at = now() WHERE id = :id")
                    .param("id", UUID.fromString(expired)).update();
        }
        List<RetrievedChunk> sources = retrieve(List.of(categoryId), "体检预约电话是多少");
        assertThat(sources).extracting(RetrievedChunk::documentId)
                .contains(UUID.fromString(validMemo));
    }

    private List<RetrievedChunk> retrieve(List<String> categoryIds, String question) {
        List<UUID> ids = categoryIds.stream().map(UUID::fromString).toList();
        return retrievalService.retrieve(ids, question, List.of(), Instant.now()).sources();
    }

    private String createMemo(String content, String categoryId, Instant validFrom,
            Instant validUntil) throws Exception {
        return createMemo(content, categoryId, validFrom, validUntil, null);
    }

    private String createMemo(String content, String categoryId, Instant validFrom,
            Instant validUntil, Instant occurredAt) throws Exception {
        StringBuilder body = new StringBuilder("{\"content\":\"" + content + "\"");
        if (categoryId != null) {
            body.append(",\"categoryId\":\"").append(categoryId).append("\"");
        }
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
                        .contentType("application/json")
                        .content(body.toString()))
                .andExpect(status().isCreated())
                .andReturn();
        return com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
                "$.data.id").toString();
    }

    private void supersede(String oldId, String byId) throws Exception {
        mockMvc.perform(put("/api/v1/memos/" + oldId + "/supersede").with(nextIp())
                        .contentType("application/json")
                        .content("{\"byMemoId\":\"" + byId + "\"}"))
                .andExpect(status().isOk());
    }

    private String putBody(String content, int version) {
        return "{\"content\":\"" + content + "\",\"version\":" + version + "}";
    }

    /** 轮询等备忘入库到 READY（10 秒上限；mock 向量网关下入库是亚秒级）。 */
    private void awaitReady(String memoId) throws Exception {
        Instant deadline = Instant.now().plusSeconds(10);
        while (!"READY".equals(statusOf(memoId))) {
            if (Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("memo not READY in 10s: " + statusOf(memoId));
            }
            Thread.sleep(100);
        }
    }

    private String statusOf(String memoId) {
        return jdbc.sql("SELECT status FROM kb_document WHERE id = ?::uuid")
                .param(memoId).query(String.class).optional().orElse("MISSING");
    }

    /** 发一条消息并收集 SSE 全文（复制 ChatStreamIntegrationTest 的做法）。 */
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

    /** SSE 文本 → 事件列表。 */
    private static List<SseEvent> parseEvents(String body) {
        List<SseEvent> events = new java.util.ArrayList<>();
        String currentName = null;
        for (String line : body.split("\n")) {
            if (line.startsWith("event:")) {
                currentName = line.substring("event:".length()).strip();
            } else if (line.startsWith("data:")) {
                events.add(new SseEvent(currentName, line.substring("data:".length()).strip()));
                currentName = null;
            }
        }
        return events;
    }

    private record SseEvent(String name, String data) {
    }

    private static String jsonPath(String json, String path) {
        return com.jayway.jsonpath.JsonPath.read(json, path).toString();
    }
}
