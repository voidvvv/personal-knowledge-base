package com.zhaokx.personalkb.document.infrastructure;

import com.zhaokx.personalkb.document.domain.DocumentTextRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * kb_document_text 仓储实现。
 */
@Repository
public class JdbcDocumentTextRepository implements DocumentTextRepository {

    private final JdbcClient jdbcClient;

    public JdbcDocumentTextRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void upsert(UUID documentId, String content) {
        jdbcClient.sql("""
                INSERT INTO kb_document_text (document_id, content, updated_at)
                SELECT id, :content, now()
                FROM kb_document WHERE id = :documentId FOR KEY SHARE
                ON CONFLICT (document_id) DO UPDATE SET content = EXCLUDED.content, updated_at = now()
                """)
                .param("documentId", documentId)
                .param("content", content)
                .update();
    }

    @Override
    public boolean upsertForClaim(com.zhaokx.personalkb.document.domain.DocumentRepository.Claim claim,
            String content) {
        // docs/05 §2.9 复审阻塞项 1：备忘解析文本只能由仍持有认领的任务写。
        // 调用方在同一事务里先 heartbeat（锁文档行）再调用本方法；这里的 EXISTS 再核对一次，
        // 覆盖"首次插入时 purge 看不到未提交行"与"旧任务在新发布之后迟到"两种时序。
        int affected = jdbcClient.sql("""
                INSERT INTO kb_document_text (document_id, content, updated_at)
                SELECT :documentId, :content, now()
                WHERE EXISTS (
                    SELECT 1 FROM kb_document d
                    WHERE d.id = :documentId AND d.status = 'PROCESSING'
                      AND d.processing_attempts = :expectedAttempts
                      AND d.ingest_revision = :expectedRevision)
                ON CONFLICT (document_id) DO UPDATE SET content = EXCLUDED.content, updated_at = now()
                WHERE EXISTS (
                    SELECT 1 FROM kb_document d
                    WHERE d.id = EXCLUDED.document_id AND d.status = 'PROCESSING'
                      AND d.processing_attempts = :expectedAttempts
                      AND d.ingest_revision = :expectedRevision)
                """)
                .param("documentId", claim.documentId())
                .param("content", content)
                .param("expectedAttempts", claim.attempts())
                .param("expectedRevision", claim.ingestRevision())
                .update();
        return affected == 1;
    }

    @Override
    public Optional<String> findContentByDocumentId(UUID documentId) {
        return jdbcClient.sql("SELECT content FROM kb_document_text WHERE document_id = :documentId")
                .param("documentId", documentId)
                .query(String.class)
                .optional();
    }
}
