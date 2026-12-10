package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 备忘编辑的修订快照（docs/05 §2.3）：每次纠错前把原文、类别、有效期与版本号写一行，
 * 供 Web/MCP 回看。检索只消费当前可见版本，不消费修订行。
 */
public record MemoRevision(
        UUID id,
        UUID documentId,
        int version,
        String content,
        MemoKind kind,
        Instant validFrom,
        Instant validUntil,
        String changeType,
        String changeNote,
        Instant createdAt) {
}
