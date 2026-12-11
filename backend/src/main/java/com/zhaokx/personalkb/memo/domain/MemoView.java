package com.zhaokx.personalkb.memo.domain;

import com.zhaokx.personalkb.document.domain.DocumentStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * 17.4 备忘对象的读模型：kb_document 与 kb_memo 的联结行（record，不可变）。
 * validity 不在库里，读出后按 17.3 现算（MemoResponse）。
 */
public record MemoView(
        UUID id,
        UUID categoryId,
        String categoryName,
        String content,
        Instant recordedAt,
        Instant updatedAt,
        int version,
        MemoKind kind,
        Instant validFrom,
        Instant validUntil,
        Instant occurredAt,
        UUID supersededBy,
        Instant supersededAt,
        DocumentStatus processingStatus,
        String errorCode,
        String errorMessage,
        long chunkCount,
        MemoOrganizeStatus organizeStatus,
        String organizeSuggestions,
        boolean imageRecognitionEnabled) {

    /** 17.3：被取代即 superseded_by 不为空。 */
    public boolean isSuperseded() {
        return supersededBy != null;
    }
}
