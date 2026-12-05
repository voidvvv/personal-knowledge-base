package com.zhaokx.personalkb.chat.domain;

import java.util.UUID;

/**
 * 检索命中的切片（8.3 检索阶段的输出）：切片字段 + 文档标题 + 引用序号 + 余弦相似度。
 * rank 在编排服务里按相似度从 1 开始编号，回答中的 [n] 与之对应。
 */
public record RetrievedChunk(
        UUID chunkId,
        UUID documentId,
        String documentTitle,
        int chunkIndex,
        String headingPath,
        String content,
        int rank,
        float similarity) {
}
