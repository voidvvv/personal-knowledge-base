package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 20.5 kb_memo_image 行的领域模型（record，不可变）。图片编号就是接口路径里的
 * imageId（表主键）；识别状态本批恒为 PENDING（里程碑六接识别流程，17.9）。
 */
public record MemoImage(
        UUID imageId,
        UUID documentId,
        int seq,
        String storageKey,
        String mimeType,
        long byteSize,
        MemoImageRecState recState,
        String recText,
        boolean recEdited,
        String recError,
        Instant createdAt,
        Instant updatedAt) {
}
