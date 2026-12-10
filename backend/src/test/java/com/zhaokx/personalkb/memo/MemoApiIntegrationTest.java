package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 17.12.1 接口层（本批九个接口）：逐个测入参校验和错误码；两处同时修改后保存的得 409；
 * 处理中也能删；取代的四步核对；列表筛选与翻页不重不漏；文档列表默认不含备忘；
 * 保存与修改后备忘会停在失败状态——这是本批的中间状态（第二批接入库读取），
 * 断言只看数据与状态字段，不把入库失败当缺陷绕开。
 */
class MemoApiIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/v1/memos";
    private static final String PRESET_ID = "9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e";
    private static final AtomicInteger IP_COUNTER = new AtomicInteger(1000);

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private com.zhaokx.personalkb.document.domain.DocumentRepository documentRepository;

    @Autowired
    private com.zhaokx.personalkb.document.domain.DocumentTextRepository documentTextRepository;

    // ---------- helpers ----------

    private RequestPostProcessor nextIp() {
        String ip = "10.11." + IP_COUNTER.getAndIncrement() + ".5";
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
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode postMemo(String body, int expectedStatus) throws Exception {
        return perform(post(BASE).contentType("application/json").content(body), expectedStatus);
    }

    /** 保存一条不带任何可选项的备忘，返回备忘编号。 */
    private String createSimpleMemo(String content) throws Exception {
        JsonNode response = postMemo("{\"content\":\"" + content + "\"}", 201);
        return response.path("data").path("id").asString();
    }

    private JsonNode getMemo(String id) throws Exception {
        return perform(get(BASE + "/" + id), 200);
    }

    private JsonNode listMemos(Map<String, String> params) throws Exception {
        var builder = get(BASE);
        params.forEach(builder::param);
        return perform(builder, 200);
    }

    private String createCategory(String name) throws Exception {
        String body = "{\"name\":\"" + name + "\",\"description\":\"备忘测试库描述\"}";
        JsonNode response = perform(post("/api/v1/categories")
                .contentType("application/json").content(body), 201);
        return response.path("data").path("id").asString();
    }

    private void setDocumentStatus(String memoId, String status) {
        jdbcClient.sql("UPDATE kb_document SET status = :status WHERE id = :id")
                .param("status", status)
                .param("id", UUID.fromString(memoId))
                .update();
    }

    /** docs/05 §2.2：取代目标必须当前可用于检索（READY 且已发布）。 */
    private void markRetrievable(String memoId) {
        jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'READY', published_ingest_revision = ingest_revision
                WHERE id = :id
                """)
                .param("id", UUID.fromString(memoId))
                .update();
    }

    private void insertForeignDocument(String categoryId, String title) {
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status,
                    file_name, storage_key, content_sha256)
                VALUES (:id, :categoryId, 'UPLOAD', :title, 'READY', 'memo-test.txt',
                    'memo-test/:id', 'memo-test')
                """)
                .param("id", UUID.randomUUID())
                .param("categoryId", UUID.fromString(categoryId))
                .param("title", title)
                .update();
    }

    // ---------- 17.4.1 保存 ----------

    @Test
    void create_withoutCategory_landsInPresetMemoCategory() throws Exception {
        JsonNode response = postMemo("{\"content\":\"供应商A的联系人换成李工了\"}", 201);
        JsonNode data = response.path("data");
        assertThat(data.path("id").asString()).isNotEmpty();
        assertThat(data.path("categoryId").asString()).isEqualTo(PRESET_ID);
        assertThat(data.path("categoryName").asString()).isEqualTo("备忘");
        assertThat(data.path("processingStatus").asString()).isEqualTo("PENDING");
        assertThat(data.path("version").asInt()).isZero();
        assertThat(data.path("validity").asString()).isEqualTo("VALID");
        assertThat(data.path("chunkCount").asLong()).isZero();
        assertThat(data.path("organizeStatus").asString()).isEqualTo("NONE");
        assertThat(data.path("suggestions").isArray()).isTrue();
    }

    @Test
    void create_withExplicitCategory_andTimes() throws Exception {
        String categoryId = createCategory("备忘-指定库-" + UUID.randomUUID().toString().substring(0, 8));
        String body = """
                {"content":"验证码七天有效：982171","categoryId":"%s",
                 "validFrom":"2026-12-01","validUntil":"2026-12-31","kind":"TEMPORARY"}
                """.formatted(categoryId);
        JsonNode data = postMemo(body, 201).path("data");
        assertThat(data.path("categoryId").asString()).isEqualTo(categoryId);
        assertThat(data.path("kind").asString()).isEqualTo("TEMPORARY");
        // 只给日期按北京时间换算：生效取 00:00，失效取 23:59:59
        assertThat(data.path("validFrom").asString()).startsWith("2026-11-30T16:00:00");
        assertThat(data.path("validUntil").asString()).startsWith("2026-12-31T15:59:59");
        assertThat(data.path("validity").asString()).isEqualTo("VALID");
    }

    @Test
    void create_validationFailures_mapTo400() throws Exception {
        // 正文为空
        JsonNode blank = postMemo("{\"content\":\"   \"}", 400);
        assertThat(blank.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        // 正文超长（默认上限 4000）
        String overlong = "字".repeat(4001);
        JsonNode over = postMemo("{\"content\":\"" + overlong + "\"}", 400);
        assertThat(over.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        // 类别取值不合法
        JsonNode badKind = postMemo("{\"content\":\"正文\",\"kind\":\"WEEKLY\"}", 400);
        assertThat(badKind.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        // 时间带时刻没有时区 → 拒绝
        JsonNode badTime = postMemo("{\"content\":\"正文\",\"validUntil\":\"2026-12-31T23:59:59\"}", 400);
        assertThat(badTime.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(badTime.path("details").get(0).path("field").asString()).isEqualTo("validUntil");
        // 生效时间不早于有效期至
        JsonNode reversed = postMemo(
                "{\"content\":\"正文\",\"validFrom\":\"2026-12-31\",\"validUntil\":\"2026-12-01\"}", 400);
        assertThat(reversed.path("code").asString()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void create_withUnknownCategory_returns404() throws Exception {
        JsonNode response = postMemo(
                "{\"content\":\"正文\",\"categoryId\":\"" + UUID.randomUUID() + "\"}", 404);
        assertThat(response.path("code").asString()).isEqualTo("NOT_FOUND");
    }

    // ---------- 17.4.1 列表、详情、修改 ----------

    @Test
    void detail_ofNonMemoDocument_returns404() throws Exception {
        String categoryId = createCategory("备忘-非备忘-" + UUID.randomUUID().toString().substring(0, 8));
        insertForeignDocument(categoryId, "普通上传文档");
        String foreignDocId = jdbcClient.sql("SELECT id FROM kb_document WHERE category_id = :id AND source_type = 'UPLOAD'")
                .param("id", UUID.fromString(categoryId))
                .query((rs, i) -> rs.getObject("id", UUID.class).toString())
                .single();
        JsonNode response = perform(get(BASE + "/" + foreignDocId), 404);
        assertThat(response.path("code").asString()).isEqualTo("NOT_FOUND");
    }

    @Test
    void update_twoConcurrentSaves_secondGets409() throws Exception {
        String id = createSimpleMemo("两处同时修改的原始内容");
        String body = """
                {"version":0,"content":"第一处保存的新内容","kind":"FACT",
                 "validFrom":null,"validUntil":null}
                """;
        JsonNode first = perform(put(BASE + "/" + id).contentType("application/json").content(body), 200);
        assertThat(first.path("data").path("version").asInt()).isEqualTo(1);
        assertThat(first.path("data").path("processingStatus").asString()).isEqualTo("PENDING");
        JsonNode second = perform(put(BASE + "/" + id).contentType("application/json").content(body), 409);
        assertThat(second.path("code").asString()).isEqualTo("MEMO_VERSION_CONFLICT");
        // 库里的正文是第一处保存的内容
        JsonNode detail = getMemo(id);
        assertThat(detail.path("data").path("content").asString()).isEqualTo("第一处保存的新内容");
    }

    @Test
    void create_withOccurredAt_roundTripAndClear() throws Exception {
        String categoryId = createCategory("备忘-事件时间-" + UUID.randomUUID().toString().substring(0, 8));
        JsonNode created = postMemo("""
                {"content":"项目上线发生在十月十日","categoryId":"%s",
                 "occurredAt":"2026-10-10","validFrom":"2026-01-01","validUntil":"2026-12-31"}
                """.formatted(categoryId), 201);
        String id = created.path("data").path("id").asString();
        // 只给日期按北京时间当天 00:00 入库
        assertThat(created.path("data").path("occurredAt").asString())
                .startsWith("2026-10-09T16:00:00");
        // 修改时传空清除事件时间，记录时间/有效时间不受影响
        JsonNode updated = perform(put(BASE + "/" + id).contentType("application/json")
                .content("""
                        {"version":0,"content":"项目上线发生在十月十日","occurredAt":null,
                         "validFrom":"2026-01-01","validUntil":"2026-12-31"}
                        """), 200);
        assertThat(updated.path("data").path("occurredAt").asString()).isEmpty();
        assertThat(updated.path("data").path("validFrom").asString()).isNotEmpty();
    }

    @Test
    void update_withoutVersion_returns400() throws Exception {
        String id = createSimpleMemo("没带版本号的修改");
        JsonNode response = perform(put(BASE + "/" + id)
                .contentType("application/json")
                .content("{\"content\":\"新内容\"}"), 400);
        assertThat(response.path("code").asString()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void update_keepsRevisionSnapshot_andAppendVersionDoesNotOverwriteOld() throws Exception {
        String id = createSimpleMemo("原始版本正文");
        perform(put(BASE + "/" + id).contentType("application/json")
                .content("{\"version\":0,\"content\":\"纠错后的正文\"}"), 200);
        JsonNode revisions = perform(get(BASE + "/" + id + "/revisions"), 200).path("data");
        assertThat(revisions).hasSize(1);
        assertThat(revisions.get(0).path("version").asInt()).isZero();
        assertThat(revisions.get(0).path("content").asString()).isEqualTo("原始版本正文");
        assertThat(revisions.get(0).path("changeType").asString()).isEqualTo("CORRECTION");

        // 追加业务版本：新建一条，不覆盖旧条，旧条仍然有效
        JsonNode appended = perform(post(BASE + "/" + id + "/versions")
                .contentType("application/json")
                .content("{\"content\":\"第二版业务内容\"}"), 201).path("data");
        String newId = appended.path("id").asString();
        assertThat(newId).isNotEqualTo(id);
        assertThat(getMemo(id).path("data").path("content").asString()).isEqualTo("纠错后的正文");
        assertThat(getMemo(id).path("data").path("validity").asString()).isEqualTo("VALID");
        JsonNode versionNotes = perform(get(BASE + "/" + id + "/revisions"), 200).path("data");
        assertThat(versionNotes).extracting(node -> node.path("changeType").asString())
                .contains("VERSION", "CORRECTION");
    }

    /**
     * docs/05 §2.3（评审批次）：追加业务版本与正文纠错不再争用同一个修订键——
     * 覆盖追加两次、追加后编辑、编辑后再追加，修订按独立标识有序。
     */
    @Test
    void revisions_appendAndCorrection_doNotCollideOnDocumentVersion() throws Exception {
        String id = createSimpleMemo("修订键解耦的原始正文");
        // 追加两次（文档业务版本不变）
        JsonNode firstAppend = perform(post(BASE + "/" + id + "/versions")
                .contentType("application/json").content("{\"content\":\"追加版本一\"}"), 201);
        assertThat(firstAppend.path("data").path("version").asInt()).isZero();
        perform(post(BASE + "/" + id + "/versions")
                .contentType("application/json").content("{\"content\":\"追加版本二\"}"), 201);
        // 追加后编辑：业务版本 0 → 1
        perform(put(BASE + "/" + id).contentType("application/json")
                .content("{\"version\":0,\"content\":\"纠错后的正文\"}"), 200);
        // 编辑后再追加
        perform(post(BASE + "/" + id + "/versions")
                .contentType("application/json").content("{\"content\":\"追加版本三\"}"), 201);

        JsonNode revisions = perform(get(BASE + "/" + id + "/revisions"), 200).path("data");
        assertThat(revisions).hasSize(4);
        java.util.Set<Long> revisionNos = new java.util.HashSet<>();
        long previous = Long.MAX_VALUE;
        for (JsonNode revision : revisions) {
            long revisionNo = revision.path("revisionNo").asLong();
            assertThat(revisionNo).isPositive();
            assertThat(revisionNos.add(revisionNo)).isTrue();
            assertThat(revisionNo).isLessThan(previous); // 按独立标识倒序
            previous = revisionNo;
        }
        assertThat(revisions).extracting(node -> node.path("changeType").asString())
                .containsExactly("VERSION", "CORRECTION", "VERSION", "VERSION");
        // 纠错快照保留纠错前的正文；追加只留说明、不覆盖旧正文
        assertThat(revisions.get(1).path("content").asString()).isEqualTo("修订键解耦的原始正文");
        assertThat(revisions.get(1).path("changeNote").asString()).isEqualTo("修改前原文");
        assertThat(revisions.get(0).path("content").asString()).isEqualTo("纠错后的正文");
    }

    @Test
    void update_clearsKindAndTimes_whenNullPassed() throws Exception {
        String categoryId = createCategory("备忘-清除-" + UUID.randomUUID().toString().substring(0, 8));
        JsonNode created = postMemo("""
                {"content":"带类别和时间","categoryId":"%s","kind":"EVENT",
                 "validFrom":"2026-12-01","validUntil":"2026-12-31"}
                """.formatted(categoryId), 201);
        String id = created.path("data").path("id").asString();
        JsonNode updated = perform(put(BASE + "/" + id).contentType("application/json").content("""
                {"version":0,"content":"带类别和时间","kind":null,
                 "validFrom":null,"validUntil":null}
                """), 200);
        assertThat(updated.path("data").path("kind").asString()).isEmpty();
        assertThat(updated.path("data").path("validFrom").asString()).isEmpty();
        assertThat(updated.path("data").path("validity").asString()).isEqualTo("VALID");
    }

    @Test
    void update_ofForeignDocument_returns404() throws Exception {
        String categoryId = createCategory("备忘-改文档-" + UUID.randomUUID().toString().substring(0, 8));
        insertForeignDocument(categoryId, "上传文档不是备忘");
        String foreignDocId = jdbcClient.sql("SELECT id FROM kb_document WHERE category_id = :id AND source_type = 'UPLOAD'")
                .param("id", UUID.fromString(categoryId))
                .query((rs, i) -> rs.getObject("id", UUID.class).toString())
                .single();
        JsonNode response = perform(put(BASE + "/" + foreignDocId)
                .contentType("application/json")
                .content("{\"version\":0,\"content\":\"新内容\"}"), 404);
        assertThat(response.path("code").asString()).isEqualTo("NOT_FOUND");
    }

    // ---------- 17.4.2 删除、有效期、失效、取代 ----------

    @Test
    void delete_whileProcessing_archivesAndHidesFromList() throws Exception {
        String id = createSimpleMemo("处理中也能删");
        setDocumentStatus(id, "PROCESSING");
        JsonNode response = perform(delete(BASE + "/" + id), 200);
        assertThat(response.path("data").isNull()).isTrue();
        // docs/05 §2.1：删除改为归档，详情仍可看，只是不在默认列表里
        JsonNode detail = getMemo(id);
        assertThat(detail.path("data").path("archivedAt").asString()).isNotEmpty();
        assertThat(idsOf(listMemos(Map.of()))).doesNotContain(id);
        assertThat(idsOf(listMemos(Map.of("includeArchived", "true")))).contains(id);
    }

    @Test
    void delete_keepsSupersedeRelations_oldMemoStaysInvalidated() throws Exception {
        String oldId = createSimpleMemo("旧联系人王工");
        String newId = createSimpleMemo("新联系人李工");
        markRetrievable(newId);
        perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + newId + "\"}"), 200);
        perform(delete(BASE + "/" + newId), 200);
        // docs/05 §2.1：删掉新证据不再自动恢复旧值；旧备忘保持 SUPERSEDED，要恢复必须显式撤销取代
        JsonNode oldMemo = getMemo(oldId);
        assertThat(oldMemo.path("data").path("supersededBy").asString()).isEqualTo(newId);
        assertThat(oldMemo.path("data").path("validity").asString()).isEqualTo("SUPERSEDED");
    }

    @Test
    void purge_clearsContentAndCitationText() throws Exception {
        String id = createSimpleMemo("需要彻底清除的敏感内容");
        jdbcClient.sql("UPDATE kb_document SET status = 'READY' WHERE id = :id")
                .param("id", UUID.fromString(id)).update();
        JsonNode purged = perform(post(BASE + "/" + id + "/purge"), 200).path("data");
        assertThat(purged.path("purgedAt").asString()).isNotEmpty();
        assertThat(purged.path("content").asString()).isEmpty();
        assertThat(jdbcClient.sql("SELECT content FROM kb_memo WHERE document_id = :id")
                .param("id", UUID.fromString(id)).query(String.class).single()).isEmpty();
        // 清除后不能恢复
        assertThat(perform(post(BASE + "/" + id + "/restore"), 409).path("code").asString())
                .isEqualTo("MEMO_ARCHIVE_CONFLICT");
    }

    /**
     * docs/05 §2.1（评审批次）：清除正文覆盖旧修订、事实值/证据、解析文本与标题，
     * 同时保住更替/审计元数据；后台入库在清除后不能再把内容写回来。
     */
    @Test
    @SuppressWarnings("checkstyle:MethodLength")
    void purge_coversRevisionsFactsTextAndTitle_andBlocksLateIngestWriteBack() throws Exception {
        String categoryId = createCategory("备忘-清除范围-" + UUID.randomUUID().toString().substring(0, 8));
        String id = postMemo("""
                {"content":"清除前正文A","categoryId":"%s","kind":"FACT"}
                """.formatted(categoryId), 201).path("data").path("id").asString();
        // 先编辑：留一条含原文的修订快照
        perform(put(BASE + "/" + id).contentType("application/json").content("""
                {"version":0,"content":"清除前正文B","kind":"FACT"}
                """), 200);
        // 建一条已确认事实（值 + 证据）
        String subject = "清除项目-" + UUID.randomUUID().toString().substring(0, 8);
        JsonNode fact = perform(post(BASE + "/" + id + "/facts").contentType("application/json").content("""
                {"subjectKey":"%s","attributeKey":"值班电话","valueType":"PHONE","valueText":"13800000009",
                 "validFrom":"2026-01-01","evidenceText":"原文证据","confirm":true}
                """.formatted(subject)), 201).path("data");
        String factId = fact.path("id").asString();
        UUID docId = UUID.fromString(id);
        // 模拟后台入库已经写完解析文本、仍持有旧认领
        jdbcClient.sql("""
                INSERT INTO kb_document_text (document_id, content) VALUES (:id, '旧正文解析文本')
                ON CONFLICT (document_id) DO UPDATE SET content = EXCLUDED.content
                """).param("id", docId).update();
        jdbcClient.sql("""
                UPDATE kb_document SET status = 'PROCESSING', processing_attempts = 1
                WHERE id = :id
                """).param("id", docId).update();
        int oldRevision = jdbcClient.sql("SELECT ingest_revision FROM kb_document WHERE id = :id")
                .param("id", docId).query(Integer.class).single();

        JsonNode purged = perform(post(BASE + "/" + id + "/purge"), 200).path("data");
        assertThat(purged.path("purgedAt").asString()).isNotEmpty();
        assertThat(purged.path("content").asString()).isEmpty();

        // 1) 备忘正文、解析文本、标题（标题是正文前缀）都不再露出原文
        assertThat(jdbcClient.sql("SELECT content FROM kb_memo WHERE document_id = :id")
                .param("id", docId).query(String.class).single()).isEmpty();
        assertThat(perform(get("/api/v1/documents/" + id + "/text"), 200)
                .path("data").path("content").asString()).isEmpty();
        JsonNode document = perform(get("/api/v1/documents/" + id), 200).path("data");
        assertThat(document.path("title").asString()).isEqualTo("已清除的备忘");
        assertThat(document.path("charCount").asLong()).isZero();
        assertThat(document.path("chunkCount").asLong()).isZero();

        // 2) 旧修订快照只清正文，变更类型等审计字段保留
        JsonNode revisions = perform(get(BASE + "/" + id + "/revisions"), 200).path("data");
        assertThat(revisions).hasSize(1);
        assertThat(revisions.get(0).path("content").asString()).isEmpty();
        assertThat(revisions.get(0).path("changeType").asString()).isEqualTo("CORRECTION");
        assertThat(revisions.get(0).path("version").asInt()).isZero();

        // 3) 事实接口直接读回：值/证据为空，状态与有效区间等元数据保留
        JsonNode facts = perform(get(BASE + "/" + id + "/facts"), 200).path("data");
        assertThat(facts).hasSize(1);
        assertThat(facts.get(0).path("valueText").asString()).isEmpty();
        assertThat(facts.get(0).path("evidenceText").isNull()).isTrue();
        assertThat(facts.get(0).path("status").asString()).isEqualTo("CONFIRMED");
        assertThat(facts.get(0).path("validFrom").asString()).isNotEmpty();
        assertThat(jdbcClient.sql("SELECT recorded_at FROM kb_memo_fact WHERE id = :id")
                .param("id", UUID.fromString(factId)).query(java.time.OffsetDateTime.class).single()).isNotNull();

        // 4) 与清除并发的迟到写入：受认领检查保护的解析文本写被跳过，旧的 markReady 被拒
        assertThat(documentTextRepository.upsertForClaim(
                new com.zhaokx.personalkb.document.domain.DocumentRepository.Claim(docId, 1, oldRevision),
                "迟到的旧正文不该写回来")).isFalse();
        assertThat(jdbcClient.sql("SELECT content FROM kb_document_text WHERE document_id = :id")
                .param("id", docId).query(String.class).single()).isEmpty();
        assertThat(documentRepository.markReady(docId, 1, oldRevision, 12, 1, "stub-embedding", 1024))
                .isFalse();
        assertThat(jdbcClient.sql("SELECT status FROM kb_document WHERE id = :id")
                .param("id", docId).query(String.class).single()).isEqualTo("READY");
    }

    @Test
    void purge_isIdempotent_andKeepsScopeMetadata() throws Exception {
        String id = createSimpleMemo("重复清除也不该出错");
        perform(post(BASE + "/" + id + "/purge"), 200);
        JsonNode again = perform(post(BASE + "/" + id + "/purge"), 200).path("data");
        assertThat(again.path("content").asString()).isEmpty();
        assertThat(again.path("purgedAt").asString()).isNotEmpty();
        // 取代链字段仍在查询里可见（未动），正文为空
        assertThat(again.path("supersededBy").isNull()).isTrue();
    }

    @Test
    void restore_archivedMemo_makesItVisibleAgain() throws Exception {
        String id = createSimpleMemo("先归档再恢复");
        perform(delete(BASE + "/" + id), 200);
        JsonNode restored = perform(post(BASE + "/" + id + "/restore"), 200).path("data");
        assertThat(restored.path("archivedAt").asString()).isEmpty();
        assertThat(idsOf(listMemos(Map.of()))).contains(id);
    }

    @Test
    void delete_missingMemo_returns404() throws Exception {
        JsonNode response = perform(delete(BASE + "/" + UUID.randomUUID()), 404);
        assertThat(response.path("code").asString()).isEqualTo("NOT_FOUND");
    }

    @Test
    void validity_setAndClear_roundTrip() throws Exception {
        String id = createSimpleMemo("设或清除有效期");
        JsonNode set = perform(put(BASE + "/" + id + "/validity").contentType("application/json")
                .content("{\"validFrom\":\"2026-12-01\",\"validUntil\":\"2026-12-31\"}"), 200);
        assertThat(set.path("data").path("validUntil").asString()).startsWith("2026-12-31T15:59:59");
        // 清除（不传或传空表示清除）：恢复有效
        JsonNode cleared = perform(put(BASE + "/" + id + "/validity").contentType("application/json")
                .content("{}"), 200);
        assertThat(cleared.path("data").path("validFrom").asString()).isEmpty();
        assertThat(cleared.path("data").path("validity").asString()).isEqualTo("VALID");
    }

    @Test
    void validity_reversedRange_returns400() throws Exception {
        String id = createSimpleMemo("有效期范围颠倒");
        JsonNode response = perform(put(BASE + "/" + id + "/validity").contentType("application/json")
                .content("{\"validFrom\":\"2026-12-31\",\"validUntil\":\"2026-12-01\"}"), 400);
        assertThat(response.path("code").asString()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void invalidate_setsValidUntilToNow_andClearsFutureValidFrom() throws Exception {
        String futureId = createSimpleMemo("从下周起才成立却要标失效");
        perform(put(BASE + "/" + futureId + "/validity").contentType("application/json")
                .content("{\"validFrom\":\"2036-01-01\"}"), 200);
        JsonNode invalidated = perform(post(BASE + "/" + futureId + "/invalidate"), 200);
        assertThat(invalidated.path("data").path("validity").asString()).isEqualTo("EXPIRED");
        assertThat(invalidated.path("data").path("validFrom").asString()).isEmpty();
        assertThat(invalidated.path("data").path("validUntil").asString()).isNotEmpty();

        String plainId = createSimpleMemo("普通标失效");
        JsonNode invalidated2 = perform(post(BASE + "/" + plainId + "/invalidate"), 200);
        assertThat(invalidated2.path("data").path("validity").asString()).isEqualTo("EXPIRED");
    }

    // ---------- 17.4.2 取代与撤销：四步核对 ----------

    @Test
    void supersede_success_returnsOldMemo_withRelation() throws Exception {
        String oldId = createSimpleMemo("旧联系人王工");
        String newId = createSimpleMemo("新联系人李工");
        markRetrievable(newId);
        JsonNode result = perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + newId + "\"}"), 200);
        assertThat(result.path("data").path("id").asString()).isEqualTo(oldId);
        assertThat(result.path("data").path("supersededBy").asString()).isEqualTo(newId);
        assertThat(result.path("data").path("supersededAt").asString()).isNotEmpty();
        assertThat(result.path("data").path("validity").asString()).isEqualTo("SUPERSEDED");
    }

    @Test
    void supersede_rejectsTargetNotYetRetrievable_sameScopeAndCycle() throws Exception {
        String oldId = createSimpleMemo("取代加严-旧");
        String pendingId = createSimpleMemo("取代加严-未入库");
        // 目标未入库（PENDING）：拒绝，旧备忘保持有效
        JsonNode pending = perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + pendingId + "\"}"), 409);
        assertThat(pending.path("code").asString()).isEqualTo("MEMO_SUPERSEDE_CONFLICT");
        assertThat(getMemo(oldId).path("data").path("validity").asString()).isEqualTo("VALID");

        // 目标属于别的知识库：拒绝
        String otherCategory = createCategory("取代加严-别的库-" + UUID.randomUUID().toString().substring(0, 8));
        String foreignTarget = postMemo("{\"content\":\"别的库的备忘\",\"categoryId\":\"" + otherCategory + "\"}", 201)
                .path("data").path("id").asString();
        markRetrievable(foreignTarget);
        JsonNode crossScope = perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + foreignTarget + "\"}"), 409);
        assertThat(crossScope.path("code").asString()).isEqualTo("MEMO_SUPERSEDE_CONFLICT");

        // 传递成环：B 取代 A 后，再让 A 取代 B 必须拒绝
        String aId = createSimpleMemo("成环-A");
        String bId = createSimpleMemo("成环-B");
        markRetrievable(bId);
        perform(put(BASE + "/" + aId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + bId + "\"}"), 200);
        markRetrievable(aId);
        JsonNode cycle = perform(put(BASE + "/" + bId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + aId + "\"}"), 409);
        // 目标 A 已被 B 取代时先被「目标已被取代」拦住；成环检查是同一把范围锁下的兜底，
        // 两种 409 都表示这次会形成循环，行为上都不写入。
        assertThat(cycle.path("code").asString())
                .isIn("MEMO_SUPERSEDE_CYCLE", "MEMO_SUPERSEDE_CONFLICT");
    }

    @Test
    void supersede_fourStepChecks_inOrder() throws Exception {
        String oldId = createSimpleMemo("取代核对-旧");
        String newId = createSimpleMemo("取代核对-新");
        // 第 1 步：{id} 不存在或不是备忘 → 404
        assertThat(perform(put(BASE + "/" + UUID.randomUUID() + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + newId + "\"}"), 404)
                .path("code").asString()).isEqualTo("NOT_FOUND");
        // 第 2 步：byMemoId 不存在或不是备忘 → 404
        assertThat(perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + UUID.randomUUID() + "\"}"), 404)
                .path("code").asString()).isEqualTo("NOT_FOUND");
        assertThat(perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":null}"), 400)
                .path("code").asString()).isEqualTo("VALIDATION_FAILED");
        // 第 3 步：两条是同一条 → 400
        assertThat(perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + oldId + "\"}"), 400)
                .path("code").asString()).isEqualTo("VALIDATION_FAILED");
        // 第 4 步：已被别的备忘取代 → 409
        markRetrievable(newId);
        perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + newId + "\"}"), 200);
        String thirdId = createSimpleMemo("取代核对-第三条");
        markRetrievable(thirdId);
        JsonNode conflict = perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + thirdId + "\"}"), 409);
        assertThat(conflict.path("code").asString()).isEqualTo("MEMO_SUPERSEDE_CONFLICT");
    }

    @Test
    void unsupersede_restoresRelation_andIsIdempotent() throws Exception {
        String oldId = createSimpleMemo("撤销取代-旧");
        String newId = createSimpleMemo("撤销取代-新");
        markRetrievable(newId);
        perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + newId + "\"}"), 200);
        JsonNode restored = perform(delete(BASE + "/" + oldId + "/supersede"), 200);
        assertThat(restored.path("data").path("id").asString()).isEqualTo(oldId);
        assertThat(restored.path("data").path("supersededBy").asString()).isEmpty();
        assertThat(restored.path("data").path("validity").asString()).isEqualTo("VALID");
        // 重复点不报错
        perform(delete(BASE + "/" + oldId + "/supersede"), 200);
    }

    @Test
    void supersede_deletedNewTarget_oldStaysInvalidated() throws Exception {
        String oldId = createSimpleMemo("取代后归档新备忘");
        String newId = createSimpleMemo("取代后归档新备忘-新");
        markRetrievable(newId);
        perform(put(BASE + "/" + oldId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + newId + "\"}"), 200);
        // docs/05 §2.1：归档新备忘不再把旧值自动复活（D24 行为已改）
        perform(delete(BASE + "/" + newId), 200);
        JsonNode oldMemo = getMemo(oldId);
        assertThat(oldMemo.path("data").path("supersededBy").asString()).isEqualTo(newId);
        assertThat(oldMemo.path("data").path("validity").asString()).isEqualTo("SUPERSEDED");
        // 显式撤销取代才恢复旧值
        perform(delete(BASE + "/" + oldId + "/supersede"), 200);
        assertThat(getMemo(oldId).path("data").path("validity").asString()).isEqualTo("VALID");
    }

    // ---------- 17.4.1 列表筛选与翻页 ----------

    @Test
    void list_filters_byValidity_categoryId_keyword_processingStatus() throws Exception {
        String categoryId = createCategory("备忘-筛选-" + UUID.randomUUID().toString().substring(0, 8));
        String validId = postMemo("{\"content\":\"筛选测试有效条\",\"categoryId\":\"" + categoryId + "\"}", 201)
                .path("data").path("id").asString();
        String expiredId = postMemo("{\"content\":\"筛选测试过期条\",\"categoryId\":\"" + categoryId + "\"}", 201)
                .path("data").path("id").asString();
        perform(put(BASE + "/" + expiredId + "/validity").contentType("application/json")
                .content("{\"validUntil\":\"2020-01-01\"}"), 200);
        String notStartedId = postMemo("{\"content\":\"筛选测试未生效条\",\"categoryId\":\"" + categoryId + "\"}", 201)
                .path("data").path("id").asString();
        perform(put(BASE + "/" + notStartedId + "/validity").contentType("application/json")
                .content("{\"validFrom\":\"2036-01-01\"}"), 200);
        String supersededId = postMemo("{\"content\":\"筛选测试被取代条\",\"categoryId\":\"" + categoryId + "\"}", 201)
                .path("data").path("id").asString();
        String replacerId = postMemo("{\"content\":\"筛选测试取代者\",\"categoryId\":\"" + categoryId + "\"}", 201)
                .path("data").path("id").asString();
        markRetrievable(replacerId);
        perform(put(BASE + "/" + supersededId).contentType("application/json")
                .content("""
                        {"version":0,"content":"筛选测试被取代条","kind":"FACT"}
                        """), 200);
        perform(put(BASE + "/" + supersededId + "/supersede").contentType("application/json")
                .content("{\"byMemoId\":\"" + replacerId + "\"}"), 200);

        // validity 四种筛选各自只列出对应状态
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId, "validity", "VALID"))))
                .containsExactlyInAnyOrder(validId, replacerId);
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId, "validity", "EXPIRED"))))
                .containsExactly(expiredId);
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId, "validity", "NOT_STARTED"))))
                .containsExactly(notStartedId);
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId, "validity", "SUPERSEDED"))))
                .containsExactly(supersededId);
        // 不带 validity：四种状态都列出来
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId))))
                .hasSize(5);
        // keyword 只搜正文
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId, "keyword", "有效条"))))
                .containsExactly(validId);
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId, "keyword", "李工")))).isEmpty();
        // validity 取值不合法 → 400
        assertThat(perform(get(BASE).param("categoryId", categoryId).param("validity", "ANY"), 400)
                .path("code").asString()).isEqualTo("VALIDATION_FAILED");
        // pendingSuggestion=true：本批 organize_suggestions 恒为 []，恒为空结果
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId, "pendingSuggestion", "true")))).isEmpty();
    }

    @Test
    void list_processingStatusFilter_worksInAnyState() throws Exception {
        String categoryId = createCategory("备忘-处理状态-" + UUID.randomUUID().toString().substring(0, 8));
        String readyId = postMemo("{\"content\":\"处理状态READY\",\"categoryId\":\"" + categoryId + "\"}", 201)
                .path("data").path("id").asString();
        String failedId = postMemo("{\"content\":\"处理状态FAILED\",\"categoryId\":\"" + categoryId + "\"}", 201)
                .path("data").path("id").asString();
        // 本批后台入库尚不认识备忘（第二批接入），直接把状态摆成目标值来测筛选本身
        setDocumentStatus(readyId, "READY");
        setDocumentStatus(failedId, "FAILED");
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId, "processingStatus", "READY"))))
                .containsExactly(readyId);
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId, "processingStatus", "FAILED"))))
                .containsExactly(failedId);
        assertThat(idsOf(listMemos(Map.of("categoryId", categoryId, "processingStatus", "PENDING")))).isEmpty();
    }

    @Test
    void list_pagination_noDuplicateNoMiss() throws Exception {
        String categoryId = createCategory("备忘-翻页-" + UUID.randomUUID().toString().substring(0, 8));
        java.util.List<String> allIds = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            allIds.add(postMemo("{\"content\":\"翻页测试第" + i + "条\",\"categoryId\":\"" + categoryId + "\"}", 201)
                    .path("data").path("id").asString());
        }
        Set<String> seen = new HashSet<>();
        int page = 1;
        while (true) {
            JsonNode data = listMemos(Map.of(
                    "categoryId", categoryId, "page", String.valueOf(page), "limit", "2")).path("data");
            JsonNode items = data.path("items");
            for (JsonNode item : items) {
                assertThat(seen.add(item.path("id").asString())).as(item.path("id").asString()).isTrue();
            }
            if (page * 2 >= data.path("total").asLong()) {
                assertThat(data.path("total").asLong()).isEqualTo(5);
                assertThat(seen).containsExactlyInAnyOrderElementsOf(allIds);
                break;
            }
            page++;
        }
        // 非法分页参数
        assertThat(perform(get(BASE).param("page", "0"), 400).path("code").asString())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(perform(get(BASE).param("limit", "101"), 400).path("code").asString())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(perform(get(BASE).param("sort", "content,asc"), 400).path("code").asString())
                .isEqualTo("VALIDATION_FAILED");
    }

    private static java.util.List<String> idsOf(JsonNode listResponse) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        listResponse.path("data").path("items").forEach(item -> ids.add(item.path("id").asString()));
        return ids;
    }

    // ---------- 17.10 第 6、7、16、17 行：文档接口遇到备忘 ----------

    @Test
    void documentList_excludesMemos_unlessSourceTypeGiven() throws Exception {
        String categoryId = createCategory("文档列表口径-" + UUID.randomUUID().toString().substring(0, 8));
        insertForeignDocument(categoryId, "上传文档");
        String memoId = postMemo("{\"content\":\"文档列表口径测试\",\"categoryId\":\"" + categoryId + "\"}", 201)
                .path("data").path("id").asString();

        JsonNode withoutSourceType = perform(get("/api/v1/documents")
                .param("categoryId", categoryId), 200);
        assertThat(documentIds(withoutSourceType)).doesNotContain(memoId);
        assertThat(documentIds(withoutSourceType)).hasSize(1);

        JsonNode withMemo = perform(get("/api/v1/documents")
                .param("categoryId", categoryId).param("sourceType", "MEMO"), 200);
        assertThat(documentIds(withMemo)).containsExactly(memoId);
    }

    @Test
    void documentEndpointsOnMemo_detailOk_textAfterIngest_file404() throws Exception {
        String categoryId = createCategory("文档接口备忘-" + UUID.randomUUID().toString().substring(0, 8));
        String memoId = postMemo("{\"content\":\"文档接口测试备忘\",\"categoryId\":\"" + categoryId + "\"}", 201)
                .path("data").path("id").asString();
        // 17.10 第 7 行：文档详情对备忘也能用（一行）
        JsonNode detail = perform(get("/api/v1/documents/" + memoId), 200);
        assertThat(detail.path("data").path("sourceType").asString()).isEqualTo("MEMO");
        assertThat(detail.path("data").path("title").asString()).isEqualTo("文档接口测试备忘");
        // 17.10 第 16 行：第二批接入入库后，全文=合成文字（正文本身）；原始文件仍 404
        awaitReady(memoId);
        JsonNode text = perform(get("/api/v1/documents/" + memoId + "/text"), 200);
        assertThat(text.path("data").path("content").asString()).isEqualTo("文档接口测试备忘");
        // 17.10 第 17 行：备忘没有原始文件，返回 404
        perform(get("/api/v1/documents/" + memoId + "/file"), 404);
    }

    /** 第二批接入入库后，备忘保存后异步入库，轮询等它到 READY（10 秒上限）。 */
    private void awaitReady(String memoId) throws Exception {
        java.time.Instant deadline = java.time.Instant.now().plusSeconds(10);
        while (!"READY".equals(perform(get("/api/v1/documents/" + memoId), 200)
                .path("data").path("status").asString())) {
            if (java.time.Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("memo not READY in 10s");
            }
            Thread.sleep(100);
        }
    }

    private static java.util.List<String> documentIds(JsonNode listResponse) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        listResponse.path("data").path("items").forEach(item -> ids.add(item.path("id").asString()));
        return ids;
    }
}
