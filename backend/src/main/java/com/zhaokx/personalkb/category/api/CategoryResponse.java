package com.zhaokx.personalkb.category.api;

import com.zhaokx.personalkb.category.domain.Category;
import java.time.Instant;
import java.util.UUID;

/**
 * 7.4 响应体 data。在方案字段之外补充 version，供前端乐观锁使用（与方案的差异记入开发进度文档）。
 * 16.10：补充 descriptionPresent（是否有描述），供知识库列表页显示"缺少描述"引导标记。
 */
public record CategoryResponse(
        UUID id,
        String name,
        String description,
        boolean descriptionPresent,
        long documentCount,
        long readyDocumentCount,
        long memoCount,
        long chunkCount,
        int version,
        Instant createdAt,
        Instant updatedAt) {

    public static CategoryResponse from(Category category) {
        return new CategoryResponse(
                category.id(),
                category.name(),
                category.description(),
                category.description() != null && !category.description().isBlank(),
                category.documentCount(),
                category.readyDocumentCount(),
                category.memoCount(),
                category.chunkCount(),
                category.version(),
                category.createdAt(),
                category.updatedAt());
    }
}
