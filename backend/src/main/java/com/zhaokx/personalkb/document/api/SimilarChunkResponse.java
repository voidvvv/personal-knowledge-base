package com.zhaokx.personalkb.document.api;

/**
 * 7.5 相似切片响应项：切片 + 余弦相似度。
 */
public record SimilarChunkResponse(ChunkResponse chunk, double similarity) {
}
