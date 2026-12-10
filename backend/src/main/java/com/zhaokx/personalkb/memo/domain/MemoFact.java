package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 最小可用的事实版本（docs/05 §2.4）：一条备忘可挂多条独立事实。
 * 业务有效区间是左闭右开 [validFrom, validUntil)；validUntil 为空表示仍成立。
 * recordedAt 是写入系统的记录时间；历史查询可分别按有效时间与记录时间筛选。
 */
public record MemoFact(
        UUID id,
        UUID documentId,
        UUID categoryId,
        String subjectKey,
        String attributeKey,
        MemoFactValueType valueType,
        String valueText,
        Instant validFrom,
        Instant validUntil,
        Instant recordedAt,
        int sourceRevision,
        int evidenceStart,
        Integer evidenceEnd,
        String evidenceText,
        MemoFactStatus status,
        UUID supersededBy,
        Instant createdAt,
        Instant updatedAt) {

    /** 有效区间是否包含 at（左闭右开）。 */
    public boolean isValidAt(Instant at) {
        return !validFrom.isAfter(at) && (validUntil == null || validUntil.isAfter(at));
    }
}
