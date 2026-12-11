package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import com.zhaokx.personalkb.memo.support.OrganizeTestChatGateway;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 17.8 整理建议的接口/持久层集成测试（Testcontainers + 假对话模型）：
 * READY 后生成、候选同库过滤、采纳三类建议、忽略、404/409、失败状态、迟到/重复结果不覆盖当前版本。
 * 需要 Docker；本批交付只跑不依赖数据库的单元测试，这些用例留给有库的环境。
 */
@TestPropertySource(properties = {
        "app.memo.organize-enabled=true",
        "app.memo.organize-timeout-seconds=5"
})
@Import(MemoOrganizeIntegrationTest.OrganizeGatewayConfig.class)
class MemoOrganizeIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/v1/memos";
    private static final AtomicInteger IP_COUNTER = new AtomicInteger(5000);

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private MemoOrganizeRepository organizeRepository;

    @Autowired
    private OrganizeTestChatGateway gateway;

    @TestConfiguration(proxyBeanMethods = false)
    static class OrganizeGatewayConfig {
        @Bean
        @Primary
        OrganizeTestChatGateway organizeTestChatGateway() {
            return new OrganizeTestChatGateway();
        }
    }

    @BeforeEach
    void resetGateway() {
        gateway.reset();
    }

    /** 一次生成三类建议的公共准备：目标先以空建议 READY，再让同文来源命中候选。 */
    private record SuggestionPair(String target, String source, String prompt, JsonNode detail) {
    }

    private SuggestionPair createAllThreePair(String content) throws Exception {
        String target = createMemo(content);
        awaitReady(target);
        awaitOrganize(target, MemoOrganizeStatus.NO_SUGGESTION);

        gateway.reset();
        // 候选只能从给模型的编号里选；source 与 target 正文相同，向量相似度 1.0 能命中候选
        gateway.answer.set("""
                {"kind":"FACT",
                 "validity":{"validUntil":"2026-12-31","evidence":"月底前给答复"},
                 "supersede":{"targetMemoId":"%s","reason":"写的是同一个联系人"}}
                """.formatted(target));
        String source = createMemo(content);
        awaitReady(source);
        awaitOrganize(source, MemoOrganizeStatus.SUCCEEDED);
        return new SuggestionPair(target, source, gateway.lastUserMessage(), getMemo(source));
    }

    @Test
    void generatesSuggestionsAfterReady() throws Exception {
        // 产品契约：取代目标预览只取目标正文前 30 字；输入刻意超过 30 字。
        // 期望值用测试自己的 substring 独立算出，不复用产品的 previewOf/TARGET_PREVIEW_CHARS。
        String content = "供应商 A 的联系人换成李工了，月底前给答复 #generate";
        int expectedPreviewChars = 30;
        assertThat(content.length()).isGreaterThan(expectedPreviewChars);
        SuggestionPair pair = createAllThreePair(content);
        // 候选只带同库当前有效备忘，排除自己；请求里没有别的候选
        assertThat(pair.prompt()).contains("<candidate id=\"" + pair.target() + "\"");
        assertThat(pair.prompt()).doesNotContain("<candidate id=\"" + pair.source() + "\"");

        JsonNode suggestions = pair.detail().path("data").path("suggestions");
        assertThat(suggestions.size()).isEqualTo(3);
        assertThat(suggestions.get(0).path("type").asString()).isEqualTo("kind");
        assertThat(suggestions.get(1).path("type").asString()).isEqualTo("validity");
        assertThat(suggestions.get(1).path("evidence").asString()).isEqualTo("月底前给答复");
        assertThat(suggestions.get(2).path("type").asString()).isEqualTo("supersede");
        String preview = suggestions.get(2).path("targetPreview").asString();
        assertThat(preview).isEqualTo(content.substring(0, expectedPreviewChars));
        assertThat(preview.length()).isEqualTo(expectedPreviewChars);
        assertThat(suggestions.get(2).path("state").asString()).isEqualTo("PENDING");

        // 列表「待整理」记号来自建议数组的 state=PENDING
        JsonNode pendingList = listMemos(Map.of("pendingSuggestion", "true", "limit", "100"));
        assertThat(idsOf(pendingList)).contains(pair.source());
    }

    @Test
    void adoptsAllThreeSuggestions() throws Exception {
        SuggestionPair pair = createAllThreePair("供应商 A 的联系人换成李工了，月底前给答复 #adopt");
        String source = pair.source();
        int versionBefore = pair.detail().path("data").path("version").asInt();
        long chunksBefore = pair.detail().path("data").path("chunkCount").asLong();

        // 采纳类别：只改 kind，不递增版本、不重新向量化
        JsonNode afterKind = postSuggestion(source, "kind", "adopt", 200).path("data");
        assertThat(afterKind.path("kind").asString()).isEqualTo("FACT");
        assertThat(afterKind.path("version").asInt()).isEqualTo(versionBefore);
        assertThat(afterKind.path("chunkCount").asLong()).isEqualTo(chunksBefore);
        assertThat(stateOf(afterKind, "kind")).isEqualTo("ADOPTED");

        // 采纳期限：有效期至写入，published 元数据立即生效，不重新向量化
        JsonNode afterValidity = postSuggestion(source, "validity", "adopt", 200).path("data");
        assertThat(afterValidity.path("validUntil").asString()).startsWith("2026-12-31T15:59:59");
        assertThat(afterValidity.path("version").asInt()).isEqualTo(versionBefore);
        assertThat(publishedValidUntil(source)).isEqualTo(Instant.parse("2026-12-31T15:59:59Z"));

        // 采纳取代：目标旧备忘被当前这条取代（方向不能反）
        postSuggestion(source, "supersede", "adopt", 200);
        assertThat(supersededBy(pair.target())).isEqualTo(UUID.fromString(source));

        // 每项只能处理一次
        assertThat(postSuggestion(source, "kind", "adopt", 409).path("code").asString())
                .isEqualTo(ErrorCode.MEMO_SUGGESTION_CONFLICT.name());
        assertThat(postSuggestion(source, "supersede", "adopt", 409).path("code").asString())
                .isEqualTo(ErrorCode.MEMO_SUGGESTION_CONFLICT.name());
    }

    @Test
    void ignoreMarksOnlyThatItemAndIsIdempotentGuard() throws Exception {
        String memo = createMemo("联系人李工，周五前确认");
        awaitReady(memo);
        awaitOrganize(memo, MemoOrganizeStatus.NO_SUGGESTION);
        seedSuggestions(memo, """
                [{"type":"kind","state":"PENDING","value":"EVENT"},
                 {"type":"validity","state":"PENDING","validUntil":"2026-12-31T15:59:59Z","evidence":"周五前确认"}]
                """);

        JsonNode afterIgnore = postSuggestion(memo, "kind", "ignore", 200).path("data");
        assertThat(stateOf(afterIgnore, "kind")).isEqualTo("IGNORED");
        assertThat(afterIgnore.path("kind").isNull()).isTrue();
        // 还有一项 PENDING，列表仍带记号
        assertThat(idsOf(listMemos(Map.of("pendingSuggestion", "true", "limit", "100")))).contains(memo);

        // 已处理过再点：409；忽略也不能改成采纳
        assertThat(postSuggestion(memo, "kind", "ignore", 409).path("code").asString())
                .isEqualTo(ErrorCode.MEMO_SUGGESTION_CONFLICT.name());
        assertThat(postSuggestion(memo, "kind", "adopt", 409).path("code").asString())
                .isEqualTo(ErrorCode.MEMO_SUGGESTION_CONFLICT.name());
        // 不存在的 type / 没有这一类建议：404
        assertThat(postSuggestion(memo, "weekly", "ignore", 404).path("code").asString())
                .isEqualTo(ErrorCode.NOT_FOUND.name());
        assertThat(postSuggestion(memo, "supersede", "ignore", 404).path("code").asString())
                .isEqualTo(ErrorCode.NOT_FOUND.name());

        postSuggestion(memo, "validity", "ignore", 200);
        assertThat(idsOf(listMemos(Map.of("pendingSuggestion", "true", "limit", "100")))).doesNotContain(memo);
    }

    @Test
    void adoptedSupersedeRechecksTargetAtClickTime() throws Exception {
        String target = createMemo("旧联系人李工");
        awaitReady(target);
        awaitOrganize(target, MemoOrganizeStatus.NO_SUGGESTION);
        String source = createMemo("联系人已经换成王工");
        awaitReady(source);
        awaitOrganize(source, MemoOrganizeStatus.NO_SUGGESTION);
        seedSuggestions(source, """
                [{"type":"supersede","state":"PENDING","targetMemoId":"%s","reason":"同一个人"}]
                """.formatted(target));

        // 点采纳之前目标被删除：409，建议保持 PENDING
        deleteMemo(target);
        JsonNode conflict = postSuggestion(source, "supersede", "adopt", 409);
        assertThat(conflict.path("code").asString()).isEqualTo(ErrorCode.MEMO_SUPERSEDE_CONFLICT.name());
        JsonNode detail = getMemo(source).path("data");
        assertThat(stateOf(detail, "supersede")).isEqualTo("PENDING");
        // 核对不过以后可以忽略，仍不报错
        postSuggestion(source, "supersede", "ignore", 200);
    }

    @Test
    void failedOrganizeLeavesMemoUsableWithoutSuggestions() throws Exception {
        // 整个输出不可解析：重试一次后 FAILED；备忘照常 READY、可详情、列表无记号
        gateway.answer.set("抱歉，我无法给出建议");
        String memo = createMemo("这条备忘的整理会失败");
        awaitReady(memo);
        awaitOrganize(memo, MemoOrganizeStatus.FAILED);

        JsonNode detail = getMemo(memo).path("data");
        assertThat(detail.path("organizeStatus").asString()).isEqualTo("FAILED");
        assertThat(detail.path("suggestions").isArray()).isTrue();
        assertThat(detail.path("suggestions").size()).isZero();
        assertThat(idsOf(listMemos(Map.of("pendingSuggestion", "true", "limit", "100")))).doesNotContain(memo);
        assertThat(gateway.calls.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void evidenceOutsideMemoBodyIsDroppedBeforeStorage() throws Exception {
        gateway.answer.set("""
                {"kind":null,
                 "validity":{"validUntil":"2026-12-31","evidence":"模型编造的期限原文"},
                 "supersede":null}
                """);
        String memo = createMemo("这条备忘没有期限说法");
        awaitReady(memo);
        awaitOrganize(memo, MemoOrganizeStatus.NO_SUGGESTION);
        JsonNode suggestions = getMemo(memo).path("data").path("suggestions");
        assertThat(suggestions.isArray()).isTrue();
        assertThat(suggestions.size()).isZero();
    }

    @Test
    void lateAndDuplicateResultsAreRejectedByVersionAndStateGuards() throws Exception {
        String memo = createMemo("联系人换人之前的老记录");
        awaitReady(memo);
        awaitOrganize(memo, MemoOrganizeStatus.NO_SUGGESTION);

        int revision = jdbcClient.sql("SELECT published_ingest_revision FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(memo)).query(Integer.class).single();
        assertThat(organizeRepository.markPending(UUID.fromString(memo), 0, revision, Instant.now())).isTrue();
        String first = "[{\"type\":\"kind\",\"state\":\"PENDING\",\"value\":\"FACT\"}]";
        assertThat(organizeRepository.saveResult(UUID.fromString(memo), 0, revision,
                MemoOrganizeStatus.SUCCEEDED, first, Instant.now())).isTrue();
        // 同版本同发布代重复结果：状态已经不是 PENDING，写不进
        assertThat(organizeRepository.saveResult(UUID.fromString(memo), 0, revision,
                MemoOrganizeStatus.SUCCEEDED, first, Instant.now())).isFalse();

        // 模拟编辑：版本加一、旧建议清空；迟到的旧版本结果写不进，也不覆盖当前版本
        jdbcClient.sql("UPDATE kb_document SET version = version + 1 WHERE id = :id")
                .param("id", UUID.fromString(memo)).update();
        jdbcClient.sql("UPDATE kb_memo SET organize_status = 'NONE', organize_suggestions = '[]',"
                        + " organize_updated_at = NULL WHERE document_id = :id")
                .param("id", UUID.fromString(memo)).update();
        assertThat(organizeRepository.saveResult(UUID.fromString(memo), 0, revision,
                MemoOrganizeStatus.SUCCEEDED, "[{\"type\":\"kind\",\"state\":\"PENDING\",\"value\":\"EVENT\"}]",
                Instant.now())).isFalse();

        JsonNode detail = getMemo(memo).path("data");
        assertThat(detail.path("organizeStatus").asString()).isEqualTo("NONE");
        assertThat(detail.path("suggestions").size()).isZero();
    }

    // ---------- helpers ----------

    private JsonNode perform(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
            int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(builder.with(nextIp()))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private RequestPostProcessor nextIp() {
        String ip = "10.51." + IP_COUNTER.getAndIncrement() + ".7";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private String createMemo(String content) throws Exception {
        JsonNode response = perform(post(BASE).contentType("application/json")
                .content("{\"content\":\"" + content + "\"}"), 201);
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

    private JsonNode postSuggestion(String memoId, String type, String action, int expectedStatus)
            throws Exception {
        return perform(post(BASE + "/" + memoId + "/suggestions/" + type + "/" + action), expectedStatus);
    }

    private void deleteMemo(String id) throws Exception {
        perform(delete(BASE + "/" + id), 200);
    }

    private void seedSuggestions(String memoId, String json) {
        jdbcClient.sql("""
                UPDATE kb_memo SET organize_status = 'SUCCEEDED',
                    organize_suggestions = CAST(:json AS jsonb), organize_updated_at = now()
                WHERE document_id = :id
                """)
                .param("json", json)
                .param("id", UUID.fromString(memoId))
                .update();
    }

    private void awaitReady(String memoId) throws Exception {
        awaitDocumentStatus(memoId, "READY");
    }

    private void awaitDocumentStatus(String memoId, String expected) throws Exception {
        Instant deadline = Instant.now().plusSeconds(15);
        while (!expected.equals(documentStatusOf(memoId))) {
            if (Instant.now().isAfter(deadline)) {
                throw new IllegalStateException(
                        "document " + memoId + " not " + expected + " within 15s: " + documentStatusOf(memoId));
            }
            Thread.sleep(100);
        }
    }

    private void awaitOrganize(String memoId, MemoOrganizeStatus expected) throws Exception {
        Instant deadline = Instant.now().plusSeconds(15);
        while (!expected.name().equals(organizeStatusOf(memoId))) {
            if (Instant.now().isAfter(deadline)) {
                throw new IllegalStateException(
                        "memo " + memoId + " organize not " + expected + " within 15s: " + organizeStatusOf(memoId));
            }
            Thread.sleep(100);
        }
    }

    private String documentStatusOf(String memoId) {
        return jdbcClient.sql("SELECT status FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(memoId))
                .query(String.class).optional().orElse("MISSING");
    }

    private String organizeStatusOf(String memoId) {
        return jdbcClient.sql("SELECT organize_status FROM kb_memo WHERE document_id = :id")
                .param("id", UUID.fromString(memoId))
                .query(String.class).optional().orElse("MISSING");
    }

    private Instant publishedValidUntil(String memoId) {
        java.time.OffsetDateTime value = jdbcClient.sql(
                        "SELECT published_memo_valid_until FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(memoId))
                .query(java.time.OffsetDateTime.class).single();
        return value == null ? null : value.toInstant();
    }

    private UUID supersededBy(String memoId) {
        return jdbcClient.sql("SELECT superseded_by FROM kb_memo WHERE document_id = :id")
                .param("id", UUID.fromString(memoId))
                .query(UUID.class).single();
    }

    private static java.util.Set<String> idsOf(JsonNode page) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (JsonNode item : page.path("data").path("items")) {
            ids.add(item.path("id").asString());
        }
        return ids;
    }

    private static String stateOf(JsonNode memo, String type) {
        for (JsonNode item : memo.path("suggestions")) {
            if (type.equals(item.path("type").asString())) {
                return item.path("state").asString();
            }
        }
        return null;
    }
}
