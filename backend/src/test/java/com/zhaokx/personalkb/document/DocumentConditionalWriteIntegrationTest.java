package com.zhaokx.personalkb.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A1（M2 评审）+ 17.5.3：markReady/markFailed/心跳的条件写入语义。条件不满足（状态不是
 * PROCESSING、attempts 或入库代号与认领时不一致）时影响行数为 0，仓储返回 false，
 * 调用方放弃写入；心跳刷新 updated_at 使巡检的 10 分钟阈值限定为"真无进展"。
 */
class DocumentConditionalWriteIntegrationTest extends AbstractIntegrationTest {

    private static final String STUB_MODEL = "stub-embedding";
    private static final int STUB_DIMS = 1024;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    void claim_thenConditionalWritesOnlyApplyWhileStillClaimed() {
        UUID id = seedDocument();
        DocumentRepository.Claim claim = documentRepository.claimPending(id).orElseThrow();
        int attempts = claim.attempts();
        int revision = claim.ingestRevision();
        assertThat(attempts).isEqualTo(1);

        // 入库代号不匹配（模拟认领后被修改重新入队、旧任务晚到）→ 写入被拒绝，状态不变
        assertThat(documentRepository.markReady(id, attempts, revision + 1, 10, 1, STUB_MODEL, STUB_DIMS))
                .isFalse();
        assertThat(documentRepository.markFailed(id, attempts, revision + 1, "EMBEDDING_FAILED", "x")).isFalse();
        assertThat(documentRepository.refreshProcessingHeartbeat(id, attempts, revision + 1)).isFalse();
        assertThat(currentStatus(id)).isEqualTo("PROCESSING");

        // attempts 不匹配（模拟期间被巡检重置、又被他人认领）→ 写入被拒绝，状态不变
        assertThat(documentRepository.markReady(id, attempts + 1, revision, 10, 1, STUB_MODEL, STUB_DIMS))
                .isFalse();
        assertThat(documentRepository.markFailed(id, attempts + 1, revision, "EMBEDDING_FAILED", "x")).isFalse();
        assertThat(documentRepository.refreshProcessingHeartbeat(id, attempts + 1, revision)).isFalse();
        assertThat(currentStatus(id)).isEqualTo("PROCESSING");

        // attempts 与入库代号都匹配 → 生效
        assertThat(documentRepository.refreshProcessingHeartbeat(id, attempts, revision)).isTrue();
        assertThat(documentRepository.markReady(id, attempts, revision, 10, 1, STUB_MODEL, STUB_DIMS)).isTrue();
        assertThat(currentStatus(id)).isEqualTo("READY");
        assertThat(currentErrorCode(id)).isNull();
        assertThat(currentAttempts(id)).isEqualTo(1);

        // 非 PROCESSING 状态：markFailed（含仅状态守卫的兜底路径）一律拒绝，不把 READY 翻成 FAILED
        assertThat(documentRepository.markFailed(id, attempts, revision, "INTERNAL_ERROR", "x")).isFalse();
        assertThat(documentRepository.markFailedIfProcessing(id, "INTERNAL_ERROR", "x")).isFalse();
        assertThat(currentStatus(id)).isEqualTo("READY");
    }

    @Test
    void resetToPending_rejectsLaterConditionalWritesFromPreviousClaim() {
        UUID id = seedDocument();
        DocumentRepository.Claim claim = documentRepository.claimPending(id).orElseThrow();
        int attempts = claim.attempts();
        int revision = claim.ingestRevision();
        documentRepository.resetToPending(id);
        assertThat(currentStatus(id)).isEqualTo("PENDING");

        // 旧处理者（认领时 attempts）随后 markReady/markFailed：状态已是 PENDING → 拒绝
        assertThat(documentRepository.markReady(id, attempts, revision, 10, 1, STUB_MODEL, STUB_DIMS)).isFalse();
        assertThat(documentRepository.markFailed(id, attempts, revision, "INTERNAL_ERROR", "x")).isFalse();
        assertThat(documentRepository.refreshProcessingHeartbeat(id, attempts, revision)).isFalse();
        assertThat(currentStatus(id)).isEqualTo("PENDING");
        assertThat(currentErrorCode(id)).isNull();
    }

    @Test
    void heartbeat_refreshesUpdatedAtSoResetStaleDoesNotTouchActiveWorker() {
        UUID id = seedDocument();
        DocumentRepository.Claim claim = documentRepository.claimPending(id).orElseThrow();
        int attempts = claim.attempts();
        int revision = claim.ingestRevision();
        // 模拟认领后已过去很久
        jdbcClient.sql("UPDATE kb_document SET updated_at = now() - interval '20 minutes' WHERE id = :id")
                .param("id", id).update();
        // 心跳刷新 updated_at → 巡检不再把它当作卡住
        assertThat(documentRepository.refreshProcessingHeartbeat(id, attempts, revision)).isTrue();
        assertThat(documentRepository.resetStaleProcessing(10)).isZero();
        assertThat(currentStatus(id)).isEqualTo("PROCESSING");

        // 对照：无心跳时，超时的 PROCESSING 会被重置
        jdbcClient.sql("UPDATE kb_document SET updated_at = now() - interval '20 minutes' WHERE id = :id")
                .param("id", id).update();
        assertThat(documentRepository.resetStaleProcessing(10)).isEqualTo(1);
        assertThat(currentStatus(id)).isEqualTo("PENDING");
    }

    @Test
    void markFailedIfProcessing_appliesToProcessingRow() {
        UUID id = seedDocument();
        assertThat(documentRepository.claimPending(id)).isPresent();
        assertThat(documentRepository.markFailedIfProcessing(id, ErrorCode.INTERNAL_ERROR.name(), "兜底")).isTrue();
        assertThat(currentStatus(id)).isEqualTo("FAILED");
        assertThat(currentErrorCode(id)).isEqualTo("INTERNAL_ERROR");
    }

    /** 直插一条最小 kb_document 行（含存储文件，便于级联清理）。 */
    private UUID seedDocument() {
        UUID categoryId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO kb_category (id, name, description, version) VALUES (:id, :name, null, 0)
                """).param("id", categoryId).param("name", "条件写入-" + id).update();
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status,
                    file_name, file_extension, mime_type, file_size, storage_key, content_sha256)
                VALUES (:id, :categoryId, 'UPLOAD', '条件写入样例', 'PENDING',
                    '条件写入样例.txt', 'txt', 'text/plain', 100, 'seeded-' || :id::text, 'seeded-hash')
                """).param("id", id).param("categoryId", categoryId).update();
        return id;
    }

    private String currentStatus(UUID id) {
        return jdbcClient.sql("SELECT status FROM kb_document WHERE id = :id")
                .param("id", id).query(String.class).single();
    }

    private int currentAttempts(UUID id) {
        Integer attempts = jdbcClient.sql("SELECT processing_attempts FROM kb_document WHERE id = :id")
                .param("id", id).query(Integer.class).single();
        return attempts == null ? 0 : attempts;
    }

    private String currentErrorCode(UUID id) {
        return jdbcClient.sql("SELECT error_code FROM kb_document WHERE id = :id")
                .param("id", id).query(String.class).optional().orElse(null);
    }
}
