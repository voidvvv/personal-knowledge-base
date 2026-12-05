package com.zhaokx.personalkb.common.web;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * 按键（客户端 IP）的令牌桶。容量等于每分钟上限，按毫秒线性回填。
 * 桶状态用不可变 record + CAS 更新，不加锁。
 * 淘汰（M5 待办第 12 项）：长期运行不无限增长——空闲桶（超过 IDLE_EVICT_MILLIS
 * 没有任何取用）在周期巡检时移除，下次访问重建为满桶（语义等价：桶空闲意味着
 * 时间回填早已把令牌补满）。巡检由取用路径按时间间隔触发，不引入额外线程。
 */
public final class TokenBucketRateLimiter {

    /** 不可变桶状态：剩余令牌数（double 便于线性回填）与上次回填时间戳（毫秒）。 */
    private record BucketState(double tokens, long refilledAtMillis) {
    }

    /** 空闲超过该时长的桶被淘汰（毫秒）。桶满的恢复时间是 60s，10 分钟远大于它。 */
    static final long IDLE_EVICT_MILLIS = 10 * 60 * 1000L;
    /** 两次淘汰巡检的最小间隔（毫秒），巡检在取用线程上执行，按此节流。 */
    static final long SWEEP_INTERVAL_MILLIS = 60 * 1000L;
    /** 桶数超过该值立即触发一次巡检（即使未到巡检间隔）。 */
    static final int SWEEP_SIZE_TRIGGER = 10_000;

    private final int limitPerMinute;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, BucketState> buckets = new ConcurrentHashMap<>();
    private final AtomicLong lastSweepAt;

    public TokenBucketRateLimiter(int limitPerMinute, LongSupplier clock) {
        this.limitPerMinute = limitPerMinute;
        this.clock = clock;
        this.lastSweepAt = new AtomicLong(clock.getAsLong());
    }

    /** 尝试取一个令牌；返回 null 表示被限流，值是建议的 Retry-After 秒数。 */
    public Long tryAcquire(String key) {
        long now = clock.getAsLong();
        maybeSweep(now);
        double refillPerMillis = limitPerMinute / 60000.0;
        while (true) {
            BucketState current = buckets.computeIfAbsent(key, k -> new BucketState(limitPerMinute, now));
            double elapsed = now - current.refilledAtMillis();
            double tokens = Math.min(limitPerMinute, current.tokens() + elapsed * refillPerMillis);

            if (tokens < 1) {
                long retryAfterSeconds = Math.max(1, (long) Math.ceil((1 - tokens) / refillPerMillis / 1000.0));
                return retryAfterSeconds;
            }
            BucketState updated = new BucketState(tokens - 1, now);
            if (buckets.replace(key, current, updated)) {
                return null;
            }
        }
    }

    public int getLimitPerMinute() {
        return limitPerMinute;
    }

    /** 当前桶数（测试与运维观察用）。 */
    public synchronized int bucketCount() {
        return buckets.size();
    }

    /**
     * 节流巡检：距上次巡检超过间隔、或桶数超过软上限时，移除空闲超阈值的桶。
     * 多线程并发触发是安全的：synchronized 只用于节流判定，移除本身幂等。
     */
    private void maybeSweep(long now) {
        if (buckets.size() > SWEEP_SIZE_TRIGGER || now - lastSweepAt.get() >= SWEEP_INTERVAL_MILLIS) {
            synchronized (this) {
                if (buckets.size() > SWEEP_SIZE_TRIGGER || now - lastSweepAt.get() >= SWEEP_INTERVAL_MILLIS) {
                    evictIdleBuckets(now);
                    lastSweepAt.set(now);
                }
            }
        }
    }

    private void evictIdleBuckets(long now) {
        buckets.values().removeIf(state -> now - state.refilledAtMillis() > IDLE_EVICT_MILLIS);
    }
}
