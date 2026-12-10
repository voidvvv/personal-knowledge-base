package com.zhaokx.personalkb.memo;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.document.application.DocumentProcessingService;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 17.5.3 processing rights (ingest revision): an old task that arrives late must have its
 * conditional writes rejected, and the row stays PENDING for the new task.
 */
class MemoProcessingRightsIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private DocumentRepository documentRepository;
    @Autowired
    private DocumentProcessingService processingService;
    @Autowired
    private com.zhaokx.personalkb.memo.domain.MemoRepository memoRepository;
    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private com.zhaokx.personalkb.document.domain.DocumentTextRepository documentTextRepository;

    @Test
    void oldTaskLateWrites_areRejected_andNewTaskCompletes() {
        UUID id = seedMemo();
        // 旧任务认领（attempt 1, revision 0）
        DocumentRepository.Claim oldClaim = documentRepository.claimPending(id).orElseThrow();
        // 认领后老板修改正文 → 入库代号+1，置回待处理（走仓储方法，避免触发异步入队）
        memoRepository.updateDocumentRowForMemoEdit(id, "联系人李工 v2", 0);
        memoRepository.updateBody(id, "联系人李工 v2", null, null, null, null);
        // 旧任务晚到写切片：三项核对不过 → 全部拒绝
        assertThat(documentRepository.refreshProcessingHeartbeat(
                id, oldClaim.attempts(), oldClaim.ingestRevision())).isFalse();
        assertThat(documentRepository.markReady(id, oldClaim.attempts(), oldClaim.ingestRevision(),
                10, 1, "stub", 1024)).isFalse();
        assertThat(documentRepository.markFailed(id, oldClaim.attempts(), oldClaim.ingestRevision(),
                "EMBEDDING_FAILED", "x")).isFalse();
        assertThat(statusOf(id)).isEqualTo("PENDING");
        // 新任务按新代号认领并完成，库里是新内容
        processingService.process(id);
        assertThat(statusOf(id)).isEqualTo("READY");
        String chunk = jdbcClient.sql("SELECT content FROM kb_chunk WHERE document_id = :id")
                .param("id", id).query(String.class).single();
        assertThat(chunk).isEqualTo("联系人李工 v2");
    }

    @Test
    void webReprocess_bumpsIngestRevision() {
        UUID id = seedWebDocument();
        long before = revisionOf(id);
        documentRepository.updateWebContentForReprocess(id, "新标题", "https://example.com/final", 200L, "hash-2");
        assertThat(revisionOf(id)).isEqualTo(before + 1);
        assertThat(statusOf(id)).isEqualTo("PENDING");
    }

    /**
     * docs/05 §2.9 复审阻塞项 1：备忘解析文本只能由当前认领写。
     * 覆盖旧 claim 迟到、新 claim 发布，以及“首次插入”与 delete 的先后关系。
     */
    @Test
    void memoParsedText_onlyWritesUnderCurrentClaim_andPurgeBeatsFirstInsert() {
        UUID id = seedMemo();
        DocumentRepository.Claim claim = documentRepository.claimPending(id).orElseThrow();
        assertThat(documentTextRepository.upsertForClaim(claim, "正文一")).isTrue();
        assertThat(textOf(id)).isEqualTo("正文一");

        // 新编辑把入库代号加一，旧任务迟到的解析文本不能再覆盖
        assertThat(memoRepository.updateDocumentRowForMemoEdit(id, "正文二", 0)).isTrue();
        assertThat(documentTextRepository.upsertForClaim(claim, "迟到的旧正文")).isFalse();
        assertThat(textOf(id)).isEqualTo("正文一");

        // 新任务按新代号认领后可发布新解析文本
        DocumentRepository.Claim newClaim = documentRepository.claimPending(id).orElseThrow();
        assertThat(documentTextRepository.upsertForClaim(newClaim, "正文二")).isTrue();
        assertThat(textOf(id)).isEqualTo("正文二");

        // 首次插入对 delete：删掉文本行再让旧 claim 首次写，delete 先提交后不能留下新行
        jdbcClient.sql("DELETE FROM kb_document_text WHERE document_id = :id").param("id", id).update();
        jdbcClient.sql("UPDATE kb_document SET status = 'PENDING', processing_attempts = 0 WHERE id = :id")
                .param("id", id).update();
        DocumentRepository.Claim firstClaim = documentRepository.claimPending(id).orElseThrow();
        assertThat(memoRepository.deleteMemoDocument(id)).isTrue();
        assertThat(documentTextRepository.upsertForClaim(firstClaim, "清除后的首插")).isFalse();
        assertThat(documentTextRepository.findContentByDocumentId(id)).isEmpty();
    }

    private String textOf(UUID id) {
        return documentTextRepository.findContentByDocumentId(id).orElse("");
    }

    // ---------- helpers ----------

    /** 直插一条 MEMO 文档行与备忘行（不经服务，避免异步入队干扰）。 */
    private UUID seedMemo() {
        UUID categoryId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO kb_category (id, name, description, version) VALUES (:id, :name, null, 0)")
                .param("id", categoryId).param("name", "代号测试-" + id).update();
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status)
                VALUES (:id, :categoryId, 'MEMO', '联系人王工 v1', 'PENDING')
                """).param("id", id).param("categoryId", categoryId).update();
        jdbcClient.sql("INSERT INTO kb_memo (document_id, content) VALUES (:id, :content)")
                .param("id", id).param("content", "联系人王工 v1").update();
        return id;
    }

    private UUID seedWebDocument() {
        UUID categoryId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO kb_category (id, name, description, version) VALUES (:id, :name, null, 0)")
                .param("id", categoryId).param("name", "代号测试-" + id).update();
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status, source_url)
                VALUES (:id, :categoryId, 'WEB', '网页标题', 'READY', :sourceUrl)
                """).param("id", id).param("categoryId", categoryId)
                .param("sourceUrl", "https://example.com/" + id).update();
        return id;
    }

    private long revisionOf(UUID id) {
        Long revision = jdbcClient.sql("SELECT ingest_revision FROM kb_document WHERE id = :id")
                .param("id", id).query(Long.class).single();
        return revision == null ? 0 : revision;
    }

    private String statusOf(UUID id) {
        return jdbcClient.sql("SELECT status FROM kb_document WHERE id = :id")
                .param("id", id).query(String.class).single();
    }
}
