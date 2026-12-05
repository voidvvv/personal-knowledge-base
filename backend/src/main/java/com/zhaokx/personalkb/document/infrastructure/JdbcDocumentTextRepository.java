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
                VALUES (:documentId, :content, now())
                ON CONFLICT (document_id) DO UPDATE SET content = EXCLUDED.content, updated_at = now()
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
