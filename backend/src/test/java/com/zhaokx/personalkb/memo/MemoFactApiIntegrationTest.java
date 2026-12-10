package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * docs/05 §2.4/§2.5 事实版本：候选不生效、确认后生效、同日午间更替两段区间、
 * 单值重叠拒绝、补录在历史可见、当前值缺失不回退、同文案不同对象不合并、修改追加版本。
 */
class MemoFactApiIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PRESET_ID = "9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e";
    private static final AtomicInteger IP_COUNTER = new AtomicInteger(5000);

    @Autowired
    private JdbcClient jdbcClient;

    private RequestPostProcessor nextIp() {
        return request -> {
            request.setRemoteAddr("10.21." + IP_COUNTER.getAndIncrement() + ".5");
            return request;
        };
    }

    private String createMemo(String content) throws Exception {
        var result = mockMvc.perform(post("/api/v1/memos").with(nextIp())
                        .contentType("application/json").content("{\"content\":\"" + content + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("id").asString();
    }

    private JsonNode createFact(String memoId, String subject, String attribute, String value,
            String validFrom, String validUntil, boolean confirm, int expectedStatus) throws Exception {
        String body = """
                {"subjectKey":"%s","attributeKey":"%s","valueType":"PHONE","valueText":"%s",
                 "validFrom":"%s","validUntil":%s,"evidenceText":"原文依据","confirm":%s}
                """.formatted(subject, attribute, value, validFrom,
                validUntil == null ? "null" : "\"" + validUntil + "\"", confirm);
        var result = mockMvc.perform(post("/api/v1/memos/" + memoId + "/facts").with(nextIp())
                        .contentType("application/json").content(body))
                .andExpect(status().is(expectedStatus)).andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode current(String subject, String attribute, String asOfValid) throws Exception {
        return currentAt(subject, attribute, asOfValid, null);
    }

    private JsonNode currentAt(String subject, String attribute, String asOfValid,
            String asOfRecorded) throws Exception {
        var builder = get("/api/v1/memo-facts/current").with(nextIp())
                .param("categoryId", PRESET_ID).param("subjectKey", subject).param("attributeKey", attribute);
        if (asOfValid != null) {
            builder.param("asOfValid", asOfValid);
        }
        if (asOfRecorded != null) {
            builder.param("asOfRecorded", asOfRecorded);
        }
        var result = mockMvc.perform(builder).andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode history(String subject, String attribute, String from, String until) throws Exception {
        return historyAt(subject, attribute, from, until, null);
    }

    private JsonNode historyAt(String subject, String attribute, String from, String until,
            String asOfRecorded) throws Exception {
        var builder = get("/api/v1/memo-facts/history").with(nextIp())
                .param("categoryId", PRESET_ID).param("subjectKey", subject).param("attributeKey", attribute);
        if (from != null) {
            builder.param("validFrom", from);
        }
        if (until != null) {
            builder.param("validUntil", until);
        }
        if (asOfRecorded != null) {
            builder.param("asOfRecorded", asOfRecorded);
        }
        return JSON.readTree(mockMvc.perform(builder).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void candidateNotEffective_untilConfirmed() throws Exception {
        String memoId = createMemo("项目甲值班电话 13800000001");
        JsonNode candidate = createFact(memoId, "项目甲", "值班电话", "13800000001",
                "2026-01-01", null, false, 201).path("data");
        assertThat(candidate.path("status").asString()).isEqualTo("CANDIDATE");
        assertThat(current("项目甲", "值班电话", "2026-06-01").path("code").asString())
                .isEqualTo("MEMO_CURRENT_VALUE_MISSING");

        var confirmed = mockMvc.perform(post("/api/v1/memos/" + memoId + "/facts/"
                        + candidate.path("id").asString() + "/confirm").with(nextIp()))
                .andExpect(status().isOk()).andReturn();
        assertThat(JSON.readTree(confirmed.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("status").asString()).isEqualTo("CONFIRMED");
        assertThat(current("项目甲", "值班电话", "2026-06-01").path("data").path("valueText").asString())
                .isEqualTo("13800000001");
    }

    @Test
    void sameDayNoonHandover_returnsTwoIntervals_andHistoryKeepsBoth() throws Exception {
        String memoId = createMemo("项目乙值班电话换人");
        JsonNode first = createFact(memoId, "项目乙", "值班电话", "13800000002",
                "2026-12-10", null, true, 201).path("data");
        JsonNode second = createFact(memoId, "项目乙", "值班电话", "13900000002",
                "2026-12-10T12:00:00+08:00", null, true, 201).path("data");
        assertThat(second.path("status").asString()).isEqualTo("CONFIRMED");

        // 中午之前 → 旧；中午之后 → 新
        assertThat(current("项目乙", "值班电话", "2026-12-10T11:00:00+08:00")
                .path("data").path("valueText").asString()).isEqualTo("13800000002");
        assertThat(current("项目乙", "值班电话", "2026-12-10T13:00:00+08:00")
                .path("data").path("valueText").asString()).isEqualTo("13900000002");

        JsonNode rows = history("项目乙", "值班电话", "2026-12-10", "2026-12-11").path("data");
        assertThat(rows).hasSize(2);
        // 旧区间在 12:00 关闭；新时序从 12:00 开始，两段都有实际边界
        String oldId = first.path("id").asString();
        for (JsonNode row : rows) {
            if (row.path("id").asString().equals(oldId)) {
                assertThat(row.path("validUntil").asString()).startsWith("2026-12-10T04:00:00");
            } else {
                assertThat(row.path("validFrom").asString()).startsWith("2026-12-10T04:00:00");
            }
        }
    }

    @Test
    void confirmedSingleValueOverlap_rejected() throws Exception {
        String memoId = createMemo("项目丙值班电话重叠");
        createFact(memoId, "项目丙", "值班电话", "13800000003", "2026-12-10", null, true, 201);
        JsonNode conflict = createFact(memoId, "项目丙", "值班电话", "13900000003",
                "2026-12-09", null, true, 409);
        assertThat(conflict.path("code").asString()).isEqualTo("MEMO_FACT_CONFLICT");
        // 数据库排他约束也守着：绕过服务直接插重叠区间会失败
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbcClient.sql("""
                        INSERT INTO kb_memo_fact (id, document_id, category_id, subject_key, attribute_key,
                            value_type, value_text, valid_from, status)
                        VALUES (:id, :documentId, :categoryId, '项目丙', '值班电话', 'PHONE', 'x',
                            '2026-12-10T00:00:00+08:00', 'CONFIRMED')
                        """)
                .param("id", UUID.randomUUID())
                .param("documentId", UUID.fromString(memoId))
                .param("categoryId", UUID.fromString(PRESET_ID))
                .update());
    }

    @Test
    void backfilledPastFact_visibleInHistory_currentValueMissingAfterRetract() throws Exception {
        String memoId = createMemo("项目丁值班电话补录");
        JsonNode fact = createFact(memoId, "项目丁", "值班电话", "13800000004",
                "2026-01-01", "2026-02-01", true, 201).path("data");
        JsonNode rows = history("项目丁", "值班电话", "2025-12-01", "2026-03-01").path("data");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).path("valueText").asString()).isEqualTo("13800000004");
        // 旧事实已明确失效、新值缺席：当前值返回缺失，不回退旧值
        assertThat(current("项目丁", "值班电话", "2026-06-01").path("code").asString())
                .isEqualTo("MEMO_CURRENT_VALUE_MISSING");

        // 显式撤销：检索当前值仍然缺失；历史区间保留
        var retracted = mockMvc.perform(post("/api/v1/memos/" + memoId + "/facts/"
                        + fact.path("id").asString() + "/retract").with(nextIp()))
                .andExpect(status().isOk()).andReturn();
        assertThat(JSON.readTree(retracted.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("status").asString()).isEqualTo("RETRACTED");
        assertThat(history("项目丁", "值班电话", "2025-12-01", "2026-03-01").path("data")).hasSize(1);
        assertThat(current("项目丁", "值班电话", "2026-06-01").path("code").asString())
                .isEqualTo("MEMO_CURRENT_VALUE_MISSING");
    }

    @Test
    void sameValueDifferentSubject_notMerged() throws Exception {
        String memoId = createMemo("两个项目值班电话相同");
        createFact(memoId, "项目戊", "值班电话", "13800000005", "2026-12-10", null, true, 201);
        createFact(memoId, "项目己", "值班电话", "13800000005", "2026-12-10", null, true, 201);
        assertThat(current("项目戊", "值班电话", "2026-12-10T13:00:00+08:00")
                .path("data").path("valueText").asString()).isEqualTo("13800000005");
        assertThat(current("项目己", "值班电话", "2026-12-10T13:00:00+08:00")
                .path("data").path("valueText").asString()).isEqualTo("13800000005");
        assertThat(jdbcClient.sql("SELECT count(*) FROM kb_memo_fact WHERE document_id = :id")
                .param("id", UUID.fromString(memoId)).query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void updateConfirmedFact_appendsVersionAndClosesOldInterval() throws Exception {
        String memoId = createMemo("项目庚值班电话修改");
        JsonNode oldFact = createFact(memoId, "项目庚", "值班电话", "13800000006",
                "2026-12-10", null, true, 201).path("data");
        String body = """
                {"valueType":"PHONE","valueText":"13900000006","validFrom":"2026-12-11",
                 "evidenceText":"改后的原文依据","confirm":true}
                """;
        var updated = mockMvc.perform(put("/api/v1/memos/" + memoId + "/facts/"
                        + oldFact.path("id").asString()).with(nextIp())
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn();
        JsonNode newFact = JSON.readTree(updated.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        assertThat(newFact.path("id").asString()).isNotEqualTo(oldFact.path("id").asString());
        assertThat(newFact.path("validFrom").asString()).startsWith("2026-12-10T16:00:00");
        assertThat(jdbcClient.sql("SELECT valid_until FROM kb_memo_fact WHERE id = :id")
                .param("id", UUID.fromString(oldFact.path("id").asString()))
                .query(java.time.OffsetDateTime.class).single()).isNotNull();
        assertThat(current("项目庚", "值班电话", "2026-12-12").path("data").path("valueText").asString())
                .isEqualTo("13900000006");
    }

    /** docs/05 §2.1（评审批次）：归档/清除后，现行值查询不再把墓碑备忘里的事实当当前值。 */
    @Test
    void archivedOrPurgedMemo_doesNotSurfaceCurrentFact() throws Exception {
        String memoId = createMemo("项目辛值班电话归档清除");
        createFact(memoId, "项目辛", "值班电话", "13800000007", "2026-12-10", null, true, 201);
        assertThat(current("项目辛", "值班电话", "2026-12-11").path("data").path("valueText").asString())
                .isEqualTo("13800000007");

        // 归档：现行值查询拿不到，但历史仍可回看（审计语义）
        mockMvc.perform(delete("/api/v1/memos/" + memoId).with(nextIp())).andExpect(status().isOk());
        assertThat(current("项目辛", "值班电话", "2026-12-11").path("code").asString())
                .isEqualTo("MEMO_CURRENT_VALUE_MISSING");
        assertThat(history("项目辛", "值班电话", "2026-12-10", "2026-12-12").path("data")).hasSize(1);

        // 恢复后可见；清除后再次隐藏
        mockMvc.perform(post("/api/v1/memos/" + memoId + "/restore").with(nextIp()))
                .andExpect(status().isOk());
        assertThat(current("项目辛", "值班电话", "2026-12-11").path("data").path("valueText").asString())
                .isEqualTo("13800000007");
        mockMvc.perform(post("/api/v1/memos/" + memoId + "/purge").with(nextIp()))
                .andExpect(status().isOk());
        assertThat(current("项目辛", "值班电话", "2026-12-11").path("code").asString())
                .isEqualTo("MEMO_CURRENT_VALUE_MISSING");
    }

    /**
     * docs/05 §2.4 评审批次：asOfRecorded 回放当时认可的区间——先确认旧值，再补录过去的更替，
     * 同一个有效时点、两个记录时点得到不同且正确的值；撤回同样按记录时刻回放。
     */
    @Test
    void asOfRecorded_reconstructsIntervalBeforeBackfilledChangeAndRetraction() throws Exception {
        String subject = "回溯项目-" + UUID.randomUUID().toString().substring(0, 8);
        String memoId = createMemo("回溯项目值班电话历史");
        JsonNode oldFact = createFact(memoId, subject, "值班电话", "13800000010",
                "2026-01-01", null, true, 201).path("data");
        java.time.Instant oldRecordedAt = java.time.Instant.parse(oldFact.path("recordedAt").asString());
        Thread.sleep(50);
        // 后补录：2026-03-01 起换成新值（记录时刻晚于旧值，业务时间在旧值之后）
        JsonNode newFact = createFact(memoId, subject, "值班电话", "13900000010",
                "2026-03-01", null, true, 201).path("data");
        java.time.Instant newRecordedAt = java.time.Instant.parse(newFact.path("recordedAt").asString());
        assertThat(newRecordedAt).isAfter(oldRecordedAt);
        String beforeChange = oldRecordedAt.plusMillis(
                Math.max(1, java.time.Duration.between(oldRecordedAt, newRecordedAt).toMillis() / 2)).toString();

        // 同一个有效时点 2026-04-01：
        // 记录时点在补录之前 → 当时认可的旧值（A），且区间仍是开放区间；
        // 记录时点在补录之后 → 新值（B）。
        JsonNode before = currentAt(subject, "值班电话", "2026-04-01", beforeChange);
        assertThat(before.path("data").path("valueText").asString()).isEqualTo("13800000010");
        JsonNode beforeHistory = historyAt(subject, "值班电话", "2026-04-01", "2026-04-02", beforeChange);
        assertThat(beforeHistory.path("data")).hasSize(1);
        assertThat(beforeHistory.path("data").get(0).path("valueText").asString()).isEqualTo("13800000010");
        assertThat(beforeHistory.path("data").get(0).path("validUntil").isNull()).isTrue();

        JsonNode after = currentAt(subject, "值班电话", "2026-04-01", newRecordedAt.toString());
        assertThat(after.path("data").path("valueText").asString()).isEqualTo("13900000010");

        // 撤回：撤回前记录视角仍能看到新值；撤回后同一有效时点没有当前值
        Thread.sleep(50);
        mockMvc.perform(post("/api/v1/memos/" + memoId + "/facts/"
                        + newFact.path("id").asString() + "/retract").with(nextIp()))
                .andExpect(status().isOk());
        String afterRetract = java.time.Instant.now().plusSeconds(1).toString();
        assertThat(currentAt(subject, "值班电话", "2026-04-01", newRecordedAt.plusMillis(1).toString())
                .path("data").path("valueText").asString()).isEqualTo("13900000010");
        assertThat(currentAt(subject, "值班电话", "2026-04-01", afterRetract)
                .path("code").asString()).isEqualTo("MEMO_CURRENT_VALUE_MISSING");
    }
}
