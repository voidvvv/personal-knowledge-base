package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import com.zhaokx.personalkb.document.domain.ContextFact;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * docs/05 §2.12：事实证据的版本边界必须按“后继自己所属文档”的发布状态判断。
 * 不同备忘各有自己的版本序号；直接用 nf.source_revision 与旧事实文档的
 * published_version 比较，会在两个方向都出错。
 */
class MemoFactCrossDocumentBoundaryIntegrationTest extends AbstractIntegrationTest {

    private static final Instant ASOF_VALID = Instant.parse("2026-10-01T00:00:00Z");

    @Autowired
    private ChunkRepository chunkRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    void successorFromPublishedOtherMemo_closesOldValue_evenWhenVersionNumbersDiffer() {
        UUID category = createCategory("跨界版本-已发布");
        UUID docA = seedMemoDocument(category, 0, 0);
        UUID docB = seedMemoDocument(category, 1, 1);
        UUID factA = insertFact(docA, category, "值班电话", "13800000001",
                Instant.parse("2026-01-01T00:00:00Z"), null, 0);
        confirmFact(factA);
        UUID factB = insertFact(docB, category, "值班电话", "13900000001",
                Instant.parse("2026-06-01T00:00:00Z"), null, 1);
        closeFact(factA, docA, Instant.parse("2026-06-01T00:00:00Z"), null, factB,
                Instant.parse("2026-06-02T00:00:00Z"));
        confirmFact(factB);

        // 旧实现比较 nf.source_revision=1 > A.published_version=0，误判为“草稿关闭未生效”，
        // 让 A 继续显示无期限旧值；修复后 B 已发布（自己的文档 v1）→ 关闭生效。
        assertThat(facts(docA)).extracting(ContextFact::factId).doesNotContain(factA);
    }

    @Test
    void successorFromUnpublishedMemo_keepsFiniteOriginalValidity_thenPublishSwitches() {
        UUID category = createCategory("跨界版本-未发布");
        UUID docA = seedMemoDocument(category, 2, 2);
        // B 从未发布：published_version 为空，不能 COALESCE 草稿版本当发布
        UUID docB = seedMemoDocument(category, 0, null);
        UUID factA = insertFact(docA, category, "值班电话", "13800000002",
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-12-31T00:00:00Z"), 2);
        confirmFact(factA);
        UUID factB = insertFact(docB, category, "值班电话", "13900000002",
                Instant.parse("2026-06-01T00:00:00Z"), null, 0);
        closeFact(factA, docA, Instant.parse("2026-06-01T00:00:00Z"),
                Instant.parse("2026-12-31T00:00:00Z"), factB, Instant.parse("2026-06-02T00:00:00Z"));
        confirmFact(factB);

        // B 未发布：A 的关闭暂不生效，恢复真实有限期限 2026-12-31，而不是无限期限
        List<ContextFact> before = facts(docA);
        assertThat(before).extracting(ContextFact::factId).contains(factA);
        assertThat(before.getFirst().validUntil()).isEqualTo(Instant.parse("2026-12-31T00:00:00Z"));
        assertThat(facts(docA, Instant.parse("2027-01-01T00:00:00Z"))).isEmpty();

        // B 以 v0 发布后关闭生效，A 不再出现
        jdbcClient.sql("UPDATE kb_document SET published_version = 0 WHERE id = :id")
                .param("id", docB).update();
        assertThat(facts(docA)).extracting(ContextFact::factId).doesNotContain(factA);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void deletedSuccessorPreservesPreviousPublicationResult(boolean published, boolean force) throws Exception {
        UUID category = createCategory("跨界版本-墓碑");
        UUID docA = seedMemoDocument(category, 2, 2);
        UUID successorCategory = force ? createCategory("待删后继库") : category;
        UUID docB = seedMemoDocument(successorCategory, 0, published ? 0 : null);
        UUID factA = insertFact(docA, category, "值班电话", "13800000003",
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-12-31T00:00:00Z"), 2);
        confirmFact(factA);
        UUID factB = insertFact(docB, successorCategory, "值班电话", "13900000003",
                Instant.parse("2026-06-01T00:00:00Z"), null, 0);
        closeFact(factA, docA, Instant.parse("2026-06-01T00:00:00Z"),
                Instant.parse("2026-12-31T00:00:00Z"), factB, Instant.parse("2026-06-02T00:00:00Z"));
        confirmFact(factB);
        List<ContextFact> before = facts(docA);
        String path = force ? "/api/v1/categories/" + successorCategory + "?force=true" : "/api/v1/memos/" + docB;
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(path)
                        .param("confirmation", force ? impactToken("/api/v1/categories/" + successorCategory) : "")
                        .with(request -> {
                            request.setRemoteAddr("10.42.1.81");
                            return request;
                        }))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        assertThat(jdbcClient.sql("SELECT replacement_effective FROM kb_deleted_memo_fact WHERE fact_id = :id")
                .param("id", factB).query(Boolean.class).single()).isEqualTo(published);
        assertThat(facts(docA)).isEqualTo(before);
        if (published) {
            assertThat(before).isEmpty();
        } else {
            assertThat(before).singleElement().extracting(ContextFact::validUntil)
                    .isEqualTo(Instant.parse("2026-12-31T00:00:00Z"));
        }
    }

    @Test
    void continuousReplacement_projectsIntervalsFromCloseSnapshotsByPublishedVersion() {
        UUID category = createCategory("跨界版本-连续");
        UUID doc = seedMemoDocument(category, 2, 0);
        UUID f1 = insertFact(doc, category, "值班电话", "13800000004",
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-12-31T00:00:00Z"), 0);
        confirmFact(f1);
        UUID f2 = insertFact(doc, category, "值班电话", "13900000004",
                Instant.parse("2026-06-01T00:00:00Z"), Instant.parse("2026-11-30T00:00:00Z"), 1);
        closeFact(f1, doc, Instant.parse("2026-06-01T00:00:00Z"),
                Instant.parse("2026-12-31T00:00:00Z"), f2, Instant.parse("2026-06-02T00:00:00Z"));
        confirmFact(f2);
        UUID f3 = insertFact(doc, category, "值班电话", "13700000004",
                Instant.parse("2026-09-01T00:00:00Z"), null, 2);
        closeFact(f2, doc, Instant.parse("2026-09-01T00:00:00Z"),
                Instant.parse("2026-11-30T00:00:00Z"), f3, Instant.parse("2026-09-02T00:00:00Z"));
        confirmFact(f3);

        // P=0：f1 被 v1 关闭暂不生效，恢复 f1 的真实有限期限；f2/f3 不在已发布证据里
        List<ContextFact> atV0 = facts(doc);
        assertThat(atV0).extracting(ContextFact::factId).containsExactly(f1);
        assertThat(atV0.getFirst().validUntil()).isEqualTo(Instant.parse("2026-12-31T00:00:00Z"));

        // P=1：f1 关闭生效；f2 被 v2 关闭暂不生效，恢复 f2 的真实有限期限
        setPublishedVersion(doc, 1);
        List<ContextFact> atV1 = facts(doc);
        assertThat(atV1).extracting(ContextFact::factId).containsExactly(f2);
        assertThat(atV1.getFirst().validUntil()).isEqualTo(Instant.parse("2026-11-30T00:00:00Z"));

        // P=2：f2 关闭生效，f3 成为当前证据
        setPublishedVersion(doc, 2);
        List<ContextFact> atV2 = facts(doc);
        assertThat(atV2).extracting(ContextFact::factId).containsExactly(f3);
    }

    private List<ContextFact> facts(UUID documentId) {
        return facts(documentId, ASOF_VALID);
    }

    private List<ContextFact> facts(UUID documentId, Instant asOfValid) {
        return chunkRepository.findVisibleFacts(List.of(documentId), asOfValid, null);
    }

    private void setPublishedVersion(UUID documentId, int publishedVersion) {
        jdbcClient.sql("UPDATE kb_document SET published_version = :v WHERE id = :id")
                .param("v", publishedVersion).param("id", documentId).update();
    }

    private UUID createCategory(String label) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO kb_category (id, name, description, version) VALUES (:id, :name, null, 0)")
                .param("id", id).param("name", label + "-" + id).update();
        return id;
    }

    private UUID seedMemoDocument(UUID categoryId, int version, Integer publishedVersion) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status, version,
                    published_version, published_ingest_revision, ingest_revision)
                VALUES (:id, :categoryId, 'MEMO', '跨文档边界', 'READY', :version,
                    :publishedVersion, 0, 0)
                """)
                .param("id", id).param("categoryId", categoryId).param("version", version)
                .param("publishedVersion", publishedVersion).update();
        jdbcClient.sql("INSERT INTO kb_memo (document_id, content) VALUES (:id, '跨文档边界')")
                .param("id", id).update();
        return id;
    }

    private UUID insertFact(UUID documentId, UUID categoryId, String attribute, String value,
            Instant validFrom, Instant validUntil, int sourceRevision) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO kb_memo_fact (id, document_id, category_id, subject_key, attribute_key,
                    value_type, value_text, valid_from, valid_until, recorded_at, source_revision,
                    evidence_start, evidence_end, evidence_text, status)
                VALUES (:id, :documentId, :categoryId, '跨文档项目', :attribute, 'PHONE', :value,
                    :validFrom, :validUntil, :recordedAt, :sourceRevision, 0, 4, :evidence, 'CANDIDATE')
                """)
                .param("id", id).param("documentId", documentId).param("categoryId", categoryId)
                .param("attribute", attribute).param("value", value)
                .param("validFrom", offset(validFrom)).param("validUntil", offset(validUntil))
                .param("recordedAt", offset(Instant.parse("2026-01-02T00:00:00Z")))
                .param("sourceRevision", sourceRevision).param("evidence", "证据-" + value).update();
        return id;
    }

    /** 先按候选插入，关闭旧区间后再确认，避免在建数据阶段撞单值排他约束。 */
    private void confirmFact(UUID factId) {
        jdbcClient.sql("UPDATE kb_memo_fact SET status = 'CONFIRMED' WHERE id = :id")
                .param("id", factId).update();
    }

    private void closeFact(UUID factId, UUID documentId, Instant newValidUntil, Instant previousValidUntil,
            UUID newFactId, Instant recordedAt) {
        jdbcClient.sql("""
                UPDATE kb_memo_fact SET valid_until = :validUntil, superseded_by = :newFactId,
                    updated_at = now() WHERE id = :id
                """).param("id", factId).param("validUntil", offset(newValidUntil))
                .param("newFactId", newFactId).update();
        jdbcClient.sql("""
                INSERT INTO kb_memo_fact_revision (id, fact_id, document_id, action,
                    previous_valid_from, previous_valid_until, previous_status, previous_superseded_by,
                    new_valid_from, new_valid_until, new_status, new_superseded_by, recorded_at)
                VALUES (:id, :factId, :documentId, 'CLOSE',
                    '2026-01-01T00:00:00Z', :previousValidUntil, 'CONFIRMED', NULL,
                    '2026-01-01T00:00:00Z', :newValidUntil, 'CONFIRMED', :newFactId, :recordedAt)
                """)
                .param("id", UUID.randomUUID()).param("factId", factId).param("documentId", documentId)
                .param("previousValidUntil", offset(previousValidUntil))
                .param("newValidUntil", offset(newValidUntil))
                .param("newFactId", newFactId).param("recordedAt", offset(recordedAt)).update();
    }

    private static OffsetDateTime offset(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
