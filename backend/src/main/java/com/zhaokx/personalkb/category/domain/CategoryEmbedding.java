package com.zhaokx.personalkb.category.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 16.10 描述向量行：某知识库的描述向量（pgvector），含模型名与更新时间。
 */
public record CategoryEmbedding(
        UUID categoryId,
        double[] embedding,
        String model,
        Instant updatedAt) {

    public CategoryEmbedding {
        embedding = embedding == null ? new double[0] : embedding.clone();
    }
}
