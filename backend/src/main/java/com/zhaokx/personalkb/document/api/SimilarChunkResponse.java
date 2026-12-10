package com.zhaokx.personalkb.document.api;

import com.zhaokx.personalkb.document.domain.ChunkRepository.SimilarChunk;
import java.time.Instant;
import java.util.UUID;

/**
 * 7.5 相似切片响应项：切片 + 余弦相似度。17.10 第 2 行：includeInvalid=true 时
 * 每一项带这条备忘的状态（17.3 四态）、生效时间、有效期至、被哪条取代；
 * 默认（includeInvalid=false）四项为 null，老的前端照常能用（只加字段不改字段）。
 */
public record SimilarChunkResponse(
        ChunkResponse chunk,
        double similarity,
        String memoStatus,
        Instant memoValidFrom,
        Instant memoValidUntil,
        UUID memoSupersededBy) {

    public static SimilarChunkResponse from(SimilarChunk row) {
        return new SimilarChunkResponse(ChunkResponse.from(row.chunk()), row.similarity(),
                row.memoStatus(), row.memoValidFrom(), row.memoValidUntil(), row.memoSupersededBy());
    }
}
