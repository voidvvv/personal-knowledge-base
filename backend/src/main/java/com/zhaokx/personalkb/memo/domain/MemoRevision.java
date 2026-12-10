package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 备忘编辑的修订快照（docs/05 §2.3）：每次纠错前把原文、类别、有效期与版本号写一行，
 * 供 Web/MCP 回看。检索只消费当前可见版本，不消费修订行。
 *
 * <p>docs/05 §2.3 评审批次：{@code revisionNo} 是修订自身的独立标识（数据库自增），
 * 业务版本 {@code version} 只表示当时文档的版本号，两者不再共用唯一键——
 * 追加业务版本与正文纠错可以落在同一个 version 上。
 */
public record MemoRevision(
        UUID id,
        long revisionNo,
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
