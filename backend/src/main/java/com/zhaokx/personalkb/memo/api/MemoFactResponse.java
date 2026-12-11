package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.memo.domain.MemoFact;
import java.time.Instant;
import java.util.UUID;

/** 事实版本响应：有效区间、记录时间、原文版本与证据位置一并返回（docs/05 §2.4）。 */
public record MemoFactResponse(
        UUID id,
        UUID documentId,
        UUID categoryId,
        String subjectKey,
        String attributeKey,
        String valueType,
        String valueText,
        Instant validFrom,
        Instant validUntil,
        Instant recordedAt,
        int sourceRevision,
        int evidenceStart,
        Integer evidenceEnd,
        String evidenceText,
        String status,
        UUID supersededBy) {

    public static MemoFactResponse from(MemoFact fact) {
        return new MemoFactResponse(fact.id(), fact.documentId(), fact.categoryId(), fact.subjectKey(),
                fact.attributeKey(), fact.valueType().name(), fact.valueText(), fact.validFrom(),
                fact.validUntil(), fact.recordedAt(), fact.sourceRevision(), fact.evidenceStart(),
                fact.evidenceEnd(), fact.evidenceText(), fact.status().name(), fact.supersededBy());
    }
}
