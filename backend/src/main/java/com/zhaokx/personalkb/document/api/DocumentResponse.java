package com.zhaokx.personalkb.document.api;

import com.zhaokx.personalkb.document.domain.Document;
import java.time.Instant;
import java.util.UUID;

/**
 * 7.5 文档对象（列表项与详情相同）。
 */
public record DocumentResponse(
        UUID id,
        UUID categoryId,
        String categoryName,
        String sourceType,
        String title,
        String status,
        String errorCode,
        String errorMessage,
        String fileName,
        String fileExtension,
        String mimeType,
        Long fileSize,
        String sourceUrl,
        String finalUrl,
        long charCount,
        long chunkCount,
        String embeddingModel,
        Integer embeddingDimensions,
        int processingAttempts,
        Instant createdAt,
        Instant updatedAt,
        Instant processedAt) {

    public static DocumentResponse from(Document document, String categoryName) {
        return new DocumentResponse(
                document.id(),
                document.categoryId(),
                categoryName,
                document.sourceType().name(),
                document.title(),
                document.status().name(),
                document.errorCode(),
                document.errorMessage(),
                document.fileName(),
                document.fileExtension(),
                document.mimeType(),
                document.fileSize(),
                document.sourceUrl(),
                document.finalUrl(),
                document.charCount(),
                document.chunkCount(),
                document.embeddingModel(),
                document.embeddingDimensions(),
                document.processingAttempts(),
                document.createdAt(),
                document.updatedAt(),
                document.processedAt());
    }
}
