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
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * 12.4 纵深防御：非 GET 请求校验 Sec-Fetch-Site 与 Origin。
 * 判定顺序（10.2 回填与项目经理 2026-12-06 裁定）：
 * 1) Origin 在允许列表（含本地开发默认来源）中直接放行，不再检查 Sec-Fetch-Site 是否 cross-site，支持前后端不同源部署；
 * 2) Sec-Fetch-Site 为不安全值时拒绝；
 * 3) Origin 存在但不在允许列表时拒绝。
 * 两个请求头都不存在时放行（命令行客户端、自动化测试）。
 * 默认放行来源是 {@link #DEFAULT_DEV_ORIGINS}；CORS_ALLOWED_ORIGINS 配置非空时覆盖默认值，
 * 生产由部署配置显式指定。同源判定解析 Origin 后严格比较 scheme+host+port（默认端口归一化）。
 */
public class CrossSiteWriteFilter implements Filter {

    /** 10.2 本地开发默认放行来源（Vite 默认端口 5173）。 */
    public static final List<String> DEFAULT_DEV_ORIGINS = List.of(
            "http://localhost:5173",
            "http://127.0.0.1:5173");

    private static final Set<String> SAFE_FETCH_SITES = Set.of("same-origin", "same-site", "none");
    private static final Set<String> PROTECTED_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final int NO_PORT = -1;
    private static final int HTTP_DEFAULT_PORT = 80;
    private static final int HTTPS_DEFAULT_PORT = 443;

    private final List<String> configuredOrigins;
    private final JsonMapper jsonMapper;

    public CrossSiteWriteFilter(CorsProperties corsProperties, JsonMapper jsonMapper) {
        this.configuredOrigins = corsProperties.allowedOrigins();
        this.jsonMapper = jsonMapper;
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
        if (origin != null && isAllowedOrigin(origin, request)) {
            chain.doFilter(req, res);
            return;
        }
        if (fetchSite != null && !SAFE_FETCH_SITES.contains(fetchSite)) {
            reject(response, request);
            return;
        }
        if (origin != null) {
            reject(response, request);
            return;
        }
        chain.doFilter(req, res);
    }

    private boolean isAllowedOrigin(String originHeader, HttpServletRequest request) {
        URI origin = tryParse(originHeader);
        if (origin == null || origin.getHost() == null) {
            return false;
        }
        if (isSameAuthority(origin, request)) {
            return true;
        }
        if (configuredOrigins.isEmpty()) {
            return DEFAULT_DEV_ORIGINS.contains(originHeader);
        }
        return configuredOrigins.contains(originHeader);
    }

    /** 解析 Origin 后严格比较 scheme、host、port（默认端口归一化，不做子串匹配）。 */
    private static boolean isSameAuthority(URI origin, HttpServletRequest request) {
        String requestScheme = request.getScheme();
        return origin.getScheme().equalsIgnoreCase(requestScheme)
                && origin.getHost().equalsIgnoreCase(request.getServerName())
                && normalizePort(origin.getPort(), origin.getScheme()) == normalizePort(
                        request.getServerPort(), requestScheme);
    }

    private static int normalizePort(int port, String scheme) {
        if (port != NO_PORT) {
            return port;
        }
        return switch (scheme.toLowerCase(java.util.Locale.ROOT)) {
            case "https" -> HTTPS_DEFAULT_PORT;
            case "http" -> HTTP_DEFAULT_PORT;
            default -> NO_PORT;
        };
    }

    private static URI tryParse(String value) {
        try {
            return new URI(value);
        } catch (URISyntaxException ex) {
            // Origin 头格式非法时按"不在允许列表"处理，由调用方拒绝请求
            return null;
        }
    }

    private void reject(HttpServletResponse response, HttpServletRequest request) throws IOException {
        response.setStatus(ErrorCode.ORIGIN_REJECTED.getHttpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String requestId = String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
        ApiResponse<Void> body = ApiResponse.fail(ErrorCode.ORIGIN_REJECTED, "跨站写请求被拒绝", null, requestId);
        response.getWriter().write(jsonMapper.writeValueAsString(body));
    }
}
