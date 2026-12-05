package com.zhaokx.personalkb.common.web;

import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.CorsProperties;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * 12.4 纵深防御：非 GET 请求校验 Sec-Fetch-Site 与 Origin。
 * 两个请求头都不存在时放行（命令行客户端、自动化测试）。
 */
public class CrossSiteWriteFilter implements Filter {

    private static final Set<String> SAFE_FETCH_SITES = Set.of("same-origin", "same-site", "none");
    private static final Set<String> PROTECTED_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final List<String> allowedOrigins;

    public CrossSiteWriteFilter(CorsProperties corsProperties) {
        this.allowedOrigins = corsProperties.allowedOrigins();
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;
        String method = request.getMethod();
        if (!PROTECTED_METHODS.contains(method)) {
            chain.doFilter(req, res);
            return;
        }
        String fetchSite = request.getHeader("Sec-Fetch-Site");
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (fetchSite == null && origin == null) {
            chain.doFilter(req, res);
            return;
        }
        if (fetchSite != null && !SAFE_FETCH_SITES.contains(fetchSite)) {
            reject(response, request);
            return;
        }
        if (origin != null && !isAllowedOrigin(origin, request)) {
            reject(response, request);
            return;
        }
        chain.doFilter(req, res);
    }

    private boolean isAllowedOrigin(String origin, HttpServletRequest request) {
        if (allowedOrigins.contains(origin)) {
            return true;
        }
        String host = request.getServerName() + ":" + request.getServerPort();
        return origin.contains(host);
    }

    private void reject(HttpServletResponse response, HttpServletRequest request) throws IOException {
        response.setStatus(ErrorCode.ORIGIN_REJECTED.getHttpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String requestId = String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
        ApiResponse<Void> body = ApiResponse.fail(ErrorCode.ORIGIN_REJECTED, "跨站写请求被拒绝", null, requestId);
        response.getWriter().write(toJson(body));
    }

    private String toJson(ApiResponse<Void> body) {
        JsonMapper mapper = JsonMapper.builder().build();
        return mapper.writeValueAsString(body);
    }
}
