package com.zhaokx.personalkb.document.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 6.3 kb_document 行的领域模型（record，不可变）。
 */
public record Document(
        UUID id,
        UUID categoryId,
        SourceType sourceType,
        String title,
        DocumentStatus status,
        String errorCode,
        String errorMessage,
        String fileName,
        String fileExtension,
        String mimeType,
        Long fileSize,
        String storageKey,
        String contentSha256,
        String sourceUrl,
        String finalUrl,
        long charCount,
        long chunkCount,
        String embeddingModel,
        Integer embeddingDimensions,
        int processingAttempts,
        int version,
        Instant createdAt,
        Instant updatedAt,
        Instant processedAt) {
}
