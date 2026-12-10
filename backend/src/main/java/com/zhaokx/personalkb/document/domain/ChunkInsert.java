package com.zhaokx.personalkb.document.domain;

import java.util.UUID;

/**
 * 切片写入载荷：切片字段 + 向量。id 与索引由调用方给定（顺序即 chunk_index）。
 */
public record ChunkInsert(
        UUID id,
        UUID documentId,
        UUID categoryId,
        int chunkIndex,
        String headingPath,
        String content,
        int charCount,
        String embeddingModel,
        /** docs/05 §2.3 评审批次：写入它的入库代号；只有与 published_ingest_revision 相同才对外服务。 */
        int ingestRevision,
        double[] embedding) {
}
