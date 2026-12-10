package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;

/**
 * 17.3 备忘的四种状态，按顺序判，取第一个成立的（D20）。
 * 查询的时候现算，不存库、不靠定时任务改状态。
 */
public enum MemoValidity {
    VALID,
    EXPIRED,
    SUPERSEDED,
    NOT_STARTED;

    /**
     * 按 17.3 的顺序判定：已被取代 → 已过期 → 未生效 → 有效。
     * 边界：有效期至那一时刻起算过期（不晚于现在即过期）；生效时间那一时刻起算有效（晚于现在才算未生效）。
     */
    public static MemoValidity compute(boolean superseded, Instant validFrom, Instant validUntil, Instant now) {
        if (superseded) {
            return SUPERSEDED;
        }
        if (validUntil != null && !validUntil.isAfter(now)) {
            return EXPIRED;
        }
        if (validFrom != null && validFrom.isAfter(now)) {
            return NOT_STARTED;
        }
        return VALID;
    }
}
