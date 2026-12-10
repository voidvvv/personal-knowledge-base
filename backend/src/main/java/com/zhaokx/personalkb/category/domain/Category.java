package com.zhaokx.personalkb.category.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 知识库类型（7.4）。业务字段只有名称与描述；documentCount/readyDocumentCount/memoCount/chunkCount
 * 是查询时聚合的统计数（D33 口径：documentCount/readyDocumentCount 不含备忘，memoCount 单列），
 * 不属于持久化字段。
 */
public record Category(
        UUID id,
        String name,
        String description,
        long documentCount,
        long readyDocumentCount,
        long memoCount,
        long chunkCount,
        int version,
        Instant createdAt,
        Instant updatedAt) {

    public Category {
        name = name == null ? "" : name.trim();
    }
}
