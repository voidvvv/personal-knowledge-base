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
        // docs/05 §2.1：清除正文与后台入库并发时，迟到的 upsert 不能在清除之后把解析文本写回来。
        // 成功写入时持有行锁，清除事务随后覆盖为空；清除先提交时这里直接跳过（含 ON CONFLICT 分支）。
        jdbcClient.sql("""
                INSERT INTO kb_document_text (document_id, content, updated_at)
                SELECT :documentId, :content, now()
                WHERE NOT EXISTS (
                    SELECT 1 FROM kb_memo m WHERE m.document_id = :documentId AND m.purged_at IS NOT NULL)
                ON CONFLICT (document_id) DO UPDATE SET content = EXCLUDED.content, updated_at = now()
                WHERE NOT EXISTS (
                    SELECT 1 FROM kb_memo m WHERE m.document_id = EXCLUDED.document_id
                      AND m.purged_at IS NOT NULL)
                """)
                .param("documentId", documentId)
                .param("content", content)
                .update();
    }

    @Override
    public Optional<String> findContentByDocumentId(UUID documentId) {
        return jdbcClient.sql("SELECT content FROM kb_document_text WHERE document_id = :documentId")
                .param("documentId", documentId)
                .query(String.class)
                .optional();
    }
}
