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
        Instant archivedAt,
        Instant purgedAt) {

    /** 17.3：被取代即 superseded_by 不为空。 */
    public boolean isSuperseded() {
        return supersededBy != null;
    }

    /** docs/05 §2.1：归档（软删除）后不进列表与检索，但仍可看详情、可显式恢复。 */
    public boolean isArchived() {
        return archivedAt != null;
    }

    /** docs/05 §2.1：清除正文后的墓碑行；正文为空，不再参与任何检索。 */
    public boolean isPurged() {
        return purgedAt != null;
    }
}
