package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 17.8.2 取最相似的三条现有备忘时的候选行。sameFactIdentity 表示候选与当前备忘
 * 有相同的 subjectKey + attributeKey（两者都相同才算）；排序时它优先于相似度。
 */
public record MemoCandidate(
        UUID memoId,
        String content,
        Instant recordedAt,
        double similarity,
        boolean sameFactIdentity) {
}
