package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 20.5 kb_memo_image 行的领域模型（record，不可变）。图片编号就是接口路径里的
 * imageId（表主键）。
 *
 * <p>V19 起带识别队列字段：尝试次数、认领凭据与认领时刻、下次可重试时刻。
 * 认领凭据是「这次识别的结果还能不能落库」的唯一凭据：编辑文字、删除图片、
 * 关闭开关都会清掉它，迟到的识别结果因此条件更新 0 行（17.9.3）。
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
        int recAttempts,
        UUID recClaimToken,
        Instant recClaimedAt,
        Instant recNextRetryAt,
        Instant createdAt,
        Instant updatedAt) {
}
