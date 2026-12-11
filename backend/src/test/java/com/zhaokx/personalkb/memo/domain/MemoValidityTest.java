package com.zhaokx.personalkb.memo.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * 17.12.1 单元：有效性的四种状态和判定顺序。
 * 判定顺序：已被取代 → 已过期 → 未生效 → 有效；边界按 17.3。
 */
class MemoValidityTest {

    private static final Instant NOW = Instant.parse("2026-12-10T08:00:00Z");

    @Test
    void noTimes_meansValidForever() {
        assertThat(MemoValidity.compute(false, null, null, NOW)).isEqualTo(MemoValidity.VALID);
    }

    @Test
    void superseded_winsOverEverything() {
        assertThat(MemoValidity.compute(true, null, NOW.plusSeconds(3600), NOW))
                .isEqualTo(MemoValidity.SUPERSEDED);
        // 已过期 + 被取代：按顺序取已被取代
        assertThat(MemoValidity.compute(true, null, NOW.minusSeconds(3600), NOW))
                .isEqualTo(MemoValidity.SUPERSEDED);
    }

    @Test
    void expiredAtBoundary_validUntilNotLaterThanNow() {
        // 有效期至从那一时刻起算过期（不晚于现在即过期）
        assertThat(MemoValidity.compute(false, null, NOW, NOW)).isEqualTo(MemoValidity.EXPIRED);
        assertThat(MemoValidity.compute(false, null, NOW.plusSeconds(1), NOW)).isEqualTo(MemoValidity.VALID);
    }

    @Test
    void notStarted_validFromLaterThanNow() {
        // 生效时间从那一时刻起算有效（晚于现在才算未生效）
        assertThat(MemoValidity.compute(false, NOW.plusSeconds(1), null, NOW))
                .isEqualTo(MemoValidity.NOT_STARTED);
        assertThat(MemoValidity.compute(false, NOW, null, NOW)).isEqualTo(MemoValidity.VALID);
    }
}
