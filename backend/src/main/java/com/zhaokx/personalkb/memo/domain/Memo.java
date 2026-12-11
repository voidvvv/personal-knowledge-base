package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 17.2.1 kb_memo 行的领域模型（record，不可变）。
 * “是否有效”不存库，由生效时间、有效期至、取代关系现算（17.3，MemoValidity）。
 */
public record Memo(
        UUID documentId,
        String content,
        Instant validFrom,
        Instant validUntil,
        Instant occurredAt,
        UUID supersededBy,
        Instant supersededAt,
        MemoKind kind,
        MemoOrganizeStatus organizeStatus,
        String organizeSuggestions,
        Instant organizeUpdatedAt,
        boolean imageRecognitionEnabled,
        Instant createdAt,
        Instant updatedAt) {
}
