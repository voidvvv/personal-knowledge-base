package com.zhaokx.personalkb.document.domain;

import java.util.Optional;
import java.util.UUID;

/**
 * 解析全文（kb_document_text）仓储。
 */
public interface DocumentTextRepository {

    void upsert(UUID documentId, String content);

    Optional<String> findContentByDocumentId(UUID documentId);
}
