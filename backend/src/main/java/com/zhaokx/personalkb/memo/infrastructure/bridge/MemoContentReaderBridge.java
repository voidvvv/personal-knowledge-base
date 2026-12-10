package com.zhaokx.personalkb.memo.infrastructure.bridge;

import com.zhaokx.personalkb.document.domain.MemoContentReader;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 20.2: MemoContentReader SPI bridge (memo side). Reads the memo body from kb_memo
 * by document id and returns it as the composed text (this batch: text = content).
 */
@Component
public class MemoContentReaderBridge implements MemoContentReader {

    private final JdbcClient jdbcClient;

    public MemoContentReaderBridge(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<String> contentFor(UUID documentId) {
        return jdbcClient.sql("SELECT content FROM kb_memo WHERE document_id = :id")
                .param("id", documentId)
                .query(String.class)
                .optional();
    }
}
