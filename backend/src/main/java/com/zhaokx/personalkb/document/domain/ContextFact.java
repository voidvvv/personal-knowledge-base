package com.zhaokx.personalkb.document.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 检索上下文里的事实版本快照（docs/05 §2.4）。放在 document 模块是为了让 chat 不依赖 memo
 * （ArchitectureTest 的分层规则），SQL 直接读 kb_memo_fact；字段与 memo 侧事实一致。
 */
public record ContextFact(
        UUID factId,
        UUID documentId,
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
        String evidenceText) {
}
