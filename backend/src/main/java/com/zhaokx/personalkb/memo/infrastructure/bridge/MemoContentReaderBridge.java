package com.zhaokx.personalkb.memo.infrastructure.bridge;

import com.zhaokx.personalkb.document.domain.MemoContentReader;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 20.2: MemoContentReader SPI bridge (memo side). Reads the memo body from kb_memo
 * by document id and returns it as the composed text (this batch: text = content;
 * 17.9 的图片识别文字留给里程碑六). Also exposes memo image storage keys to the
 * force-delete cleanup chain (17.10 第 20 行 / 20.5).
 */
@Component
public class MemoContentReaderBridge implements MemoContentReader {

    private final JdbcClient jdbcClient;
    private final MemoImageRepository memoImageRepository;

    public MemoContentReaderBridge(JdbcClient jdbcClient, MemoImageRepository memoImageRepository) {
        this.jdbcClient = jdbcClient;
        this.memoImageRepository = memoImageRepository;
    }

    @Override
    public Optional<String> contentFor(UUID documentId) {
        return jdbcClient.sql("SELECT content FROM kb_memo WHERE document_id = :id")
                .param("id", documentId)
                .query(String.class)
                .optional();
    }

    @Override
    public List<String> imageStorageKeysFor(UUID documentId) {
        return memoImageRepository.findByDocumentId(documentId).stream()
                .map(image -> image.storageKey())
                .toList();
    }
}
