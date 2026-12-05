package com.zhaokx.personalkb.common.web;

import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.config.RateLimitProperties;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 持有三类桶的限流器。时钟可注入，测试用它模拟时间推进。
 */
@Component
public class RateLimitBuckets {

    private final RateLimitProperties properties;
    private final Map<RateLimitBucket, TokenBucketRateLimiter> limiters;

    public RateLimitBuckets(RateLimitProperties properties) {
        this.properties = properties;
        limiters = new EnumMap<>(RateLimitBucket.class);
        limiters.put(RateLimitBucket.DEFAULT, new TokenBucketRateLimiter(properties.defaultPerMinute(), System::currentTimeMillis));
        limiters.put(RateLimitBucket.CHAT, new TokenBucketRateLimiter(properties.chatPerMinute(), System::currentTimeMillis));
        limiters.put(RateLimitBucket.INGEST, new TokenBucketRateLimiter(properties.ingestPerMinute(), System::currentTimeMillis));
    }

    /** 统一响应体序列化（Jackson 3）。 */
    public String toJson(ApiResponse<Void> body) {
        return JsonMapper.builder().build().writeValueAsString(body);
    }

    public TokenBucketRateLimiter limiter(RateLimitBucket bucket) {
        return limiters.get(bucket);
    }
}
