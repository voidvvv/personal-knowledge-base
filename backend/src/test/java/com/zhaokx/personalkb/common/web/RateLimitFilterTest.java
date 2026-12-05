package com.zhaokx.personalkb.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.common.config.RateLimitProperties;
import jakarta.servlet.ServletException;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * 限流过滤器：/api/** 内按桶限流；429 带 Retry-After 与统一响应体。
 */
class RateLimitFilterTest {

    private RateLimitFilter newFilter() {
        var buckets = new RateLimitBuckets(new RateLimitProperties(2, 1, 1), JsonMapper.builder().build());
        return new RateLimitFilter(buckets);
    }

    private MockHttpServletResponse run(RateLimitFilter filter, MockHttpServletRequest request, String remoteAddr)
            throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.setRemoteAddr(remoteAddr);
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void fourthRequest_exceedsLimit_returns429WithRetryAfter() throws ServletException, IOException {
        String uri = "/api/v1/system/status";
        RateLimitFilter filter = newFilter();
        assertThat(run(filter, new MockHttpServletRequest("GET", uri), "10.0.0.1").getStatus()).isEqualTo(200);
        assertThat(run(filter, new MockHttpServletRequest("GET", uri), "10.0.0.1").getStatus()).isEqualTo(200);
        MockHttpServletResponse rejected = run(filter, new MockHttpServletRequest("GET", uri), "10.0.0.1");
        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getHeader("Retry-After")).isNotNull();
        assertThat(rejected.getContentAsString()).contains("RATE_LIMITED").contains("\"success\":false");
    }

    @Test
    void chatBucket_usesTighterLimit() throws ServletException, IOException {
        String uri = "/api/v1/chat/sessions/1/messages";
        RateLimitFilter filter = newFilter();
        assertThat(run(filter, new MockHttpServletRequest("POST", uri), "10.0.0.2").getStatus()).isEqualTo(200);
        MockHttpServletResponse rejected = run(filter, new MockHttpServletRequest("POST", uri), "10.0.0.2");
        assertThat(rejected.getStatus()).isEqualTo(429);
    }

    @Test
    void actuator_isNotRateLimited() throws ServletException, IOException {
        RateLimitFilter filter = newFilter();
        for (int i = 0; i < 5; i++) {
            assertThat(run(filter, new MockHttpServletRequest("GET", "/actuator/health"), "10.0.0.3").getStatus()).isEqualTo(200);
        }
    }
}
