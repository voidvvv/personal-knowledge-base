package com.zhaokx.personalkb.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * 令牌桶：容量内放行、超限拒绝并给出 Retry-After、时间推进后恢复、按键隔离。
 */
class TokenBucketRateLimiterTest {

    @Test
    void allowsUpToLimit_thenRejects() {
        AtomicLong now = new AtomicLong(0);
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(3, now::get);
        assertThat(limiter.tryAcquire("ip-a")).isNull();
        assertThat(limiter.tryAcquire("ip-a")).isNull();
        assertThat(limiter.tryAcquire("ip-a")).isNull();
        assertThat(limiter.tryAcquire("ip-a")).isNotNull();
    }

    @Test
    void recoversAfterRefillWindow() {
        AtomicLong now = new AtomicLong(0);
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(2, now::get);
        assertThat(limiter.tryAcquire("ip")).isNull();
        assertThat(limiter.tryAcquire("ip")).isNull();
        Long retryAfter = limiter.tryAcquire("ip");
        assertThat(retryAfter).isNotNull();
        now.set(60_000);
        assertThat(limiter.tryAcquire("ip")).isNull();
    }

    @Test
    void keysAreIsolated() {
        AtomicLong now = new AtomicLong(0);
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(1, now::get);
        assertThat(limiter.tryAcquire("ip-1")).isNull();
        assertThat(limiter.tryAcquire("ip-2")).isNull();
        assertThat(limiter.tryAcquire("ip-1")).isNotNull();
    }

    @Test
    void retryAfter_isAtLeastOneSecond() {
        AtomicLong now = new AtomicLong(0);
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(120, now::get);
        for (int i = 0; i < 120; i++) {
            assertThat(limiter.tryAcquire("ip")).isNull();
        }
        Long retryAfter = limiter.tryAcquire("ip");
        assertThat(retryAfter).isGreaterThanOrEqualTo(1L);
    }

    /** M5 第 12 项：空闲超阈值的桶被淘汰，长期运行不无限增长。 */
    @Test
    void idleBucket_evictedAfterIdleThreshold_onLaterAcquire() {
        AtomicLong now = new AtomicLong(0);
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(120, now::get);
        limiter.tryAcquire("ip-old");
        now.set(TokenBucketRateLimiter.IDLE_EVICT_MILLIS + 1);
        limiter.tryAcquire("ip-new");
        assertThat(limiter.bucketCount()).isEqualTo(1);
    }

    @Test
    void recentlyUsedBucket_survivesSweep() {
        AtomicLong now = new AtomicLong(0);
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(120, now::get);
        limiter.tryAcquire("ip-kept");
        now.set(TokenBucketRateLimiter.SWEEP_INTERVAL_MILLIS);
        limiter.tryAcquire("ip-other");
        assertThat(limiter.bucketCount()).isEqualTo(2);
    }
}
