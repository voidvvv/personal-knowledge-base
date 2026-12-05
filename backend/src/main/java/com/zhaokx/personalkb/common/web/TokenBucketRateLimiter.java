package com.zhaokx.personalkb.common.web;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 按键（客户端 IP）的令牌桶。容量等于每分钟上限，按毫秒线性回填。
 * 桶状态用不可变 record + CAS 更新，不加锁。
 */
public final class TokenBucketRateLimiter {

    /** 不可变桶状态：剩余令牌数（double 便于线性回填）与上次回填时间戳（毫秒）。 */
    private record BucketState(double tokens, long refilledAtMillis) {
    }

    private final int limitPerMinute;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, BucketState> buckets = new ConcurrentHashMap<>();

    public TokenBucketRateLimiter(int limitPerMinute, LongSupplier clock) {
        this.limitPerMinute = limitPerMinute;
        this.clock = clock;
    }

    /** 尝试取一个令牌；返回 null 表示被限流，值是建议的 Retry-After 秒数。 */
    public Long tryAcquire(String key) {
        long now = clock.getAsLong();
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
}
