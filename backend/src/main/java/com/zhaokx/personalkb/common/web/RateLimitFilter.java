package com.zhaokx.personalkb.common.web;

import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 12.4 限流过滤器：只作用于 /api/**，按客户端 IP 分桶。
 * 超限返回 429 RATE_LIMITED 统一响应体并带 Retry-After（秒）。
 */
public class RateLimitFilter implements Filter {

    private final RateLimitBuckets buckets;

    public RateLimitFilter(RateLimitBuckets buckets) {
        this.buckets = buckets;
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;
        if (!request.getRequestURI().startsWith("/api/")) {
            chain.doFilter(req, res);
            return;
        }
        RateLimitBucket bucket = RateLimitBucket.classify(request.getRequestURI(), request.getMethod());

        Long retryAfter = buckets.limiter(bucket).tryAcquire(ClientIpResolver.resolve(request));
        if (retryAfter != null) {
            writeTooManyRequests(response, retryAfter, request);
            return;
        }
        chain.doFilter(req, res);
    }

    private void writeTooManyRequests(HttpServletResponse response, Long retryAfterSeconds, HttpServletRequest request) throws IOException {
        response.setStatus(ErrorCode.RATE_LIMITED.getHttpStatus());
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String requestId = String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
        ApiResponse<Void> body = ApiResponse.fail(ErrorCode.RATE_LIMITED, "请求过于频繁，请稍后重试", null, requestId);
        response.getWriter().write(buckets.toJson(body));
    }
}
