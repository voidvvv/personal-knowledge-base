package com.zhaokx.personalkb.common.web;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;

/**
 * 7.1：每个响应带 X-Request-Id。请求自带合法 ID 就沿用（限 64 字符与安全字符集），
 * 否则生成 UUID。写进 MDC 供日志使用，响应头与请求属性各放一份。
 */
public class RequestIdFilter implements Filter {

    public static final String REQUEST_ID_ATTRIBUTE = "kb.requestId";
    public static final String REQUEST_ID_HEADER = "X-Request-Id";

    private static final java.util.regex.Pattern SAFE_ID = java.util.regex.Pattern.compile("[A-Za-z0-9-]{8,64}");

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;
        String requestId = extractRequestId(request);
        MDC.put("requestId", requestId);
        request.setAttribute(REQUEST_ID_ATTRIBUTE, requestId);
        try {
            response.setHeader(REQUEST_ID_HEADER, requestId);
            chain.doFilter(req, res);
        } finally {
            MDC.remove("requestId");
        }
    }

    private String extractRequestId(HttpServletRequest request) {
        String incoming = request.getHeader(REQUEST_ID_HEADER);
        if (incoming == null) {
            return UUID.randomUUID().toString();
        }
        String trimmed = incoming.trim();
        return SAFE_ID.matcher(trimmed).matches() ? trimmed : UUID.randomUUID().toString();
    }
}
