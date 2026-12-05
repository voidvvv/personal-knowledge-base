package com.zhaokx.personalkb.category.api;

import com.zhaokx.personalkb.category.domain.Category;
import java.time.Instant;
import java.util.UUID;

/**
 * 7.4 响应体 data。在方案字段之外补充 version，供前端乐观锁使用（与方案的差异记入开发进度文档）。
 */
public record CategoryResponse(
        UUID id,
        String name,
        String description,
        long documentCount,
        long readyDocumentCount,
        long chunkCount,
        int version,
        Instant createdAt,
        Instant updatedAt) {

    public static CategoryResponse from(Category category) {
        return new CategoryResponse(
                category.id(),
                category.name(),
                category.description(),
                category.documentCount(),
                category.readyDocumentCount(),
                category.chunkCount(),
                category.version(),
                category.createdAt(),
                category.updatedAt());
    }
}
