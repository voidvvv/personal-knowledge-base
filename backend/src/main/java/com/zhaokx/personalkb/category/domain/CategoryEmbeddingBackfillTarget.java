package com.zhaokx.personalkb.category.domain;

import java.util.UUID;

/**
 * 16.10 描述向量回填目标：一条 = 一个"描述非空且（缺行或过期）"的知识库。
 * 描述文本一并带出，回填时直接 embed。
 */
public record CategoryEmbeddingBackfillTarget(UUID categoryId, String description) {
}
