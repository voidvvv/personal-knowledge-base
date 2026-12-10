package com.zhaokx.personalkb.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.common.config.CorsProperties;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * 12.4 + 10.2 回填（2026-12-06）：Origin 允许列表（含本地开发默认来源）优先于 Sec-Fetch-Site；
 * Sec-Fetch-Site 不安全值拒绝；Origin 存在但不在允许列表拒绝；两请求头都不存在放行。
 * 同源判定解析 Origin 后严格比较 scheme+host+port（默认端口归一化），配置非空时覆盖默认来源。
 */
class CrossSiteWriteFilterTest {

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final String PROTECTED_PATH = "/api/v1/categories";

    /** 默认配置（CORS_ALLOWED_ORIGINS 为空）：本地开发默认放行来源生效。 */
    private final CrossSiteWriteFilter defaultConfigFilter =
            new CrossSiteWriteFilter(new CorsProperties(List.of()), JSON_MAPPER);

    /** 配置覆盖：CORS_ALLOWED_ORIGINS 非空时默认来源不再放行。 */
    private final CrossSiteWriteFilter configuredFilter =
            new CrossSiteWriteFilter(new CorsProperties(List.of("https://kb.example.com")), JSON_MAPPER);

    private MockHttpServletResponse run(CrossSiteWriteFilter filter, MockHttpServletRequest request)
            throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private static MockHttpServletRequest postRequest() {
        return new MockHttpServletRequest("POST", PROTECTED_PATH);
    }

    @Test
    void postWithoutHeaders_passes() throws ServletException, IOException {
        assertThat(run(defaultConfigFilter, postRequest()).getStatus()).isEqualTo(200);
    }

    @Test
    void postWithCrossSiteHeader_isRejected() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Sec-Fetch-Site", "cross-site");
        MockHttpServletResponse response = run(defaultConfigFilter, request);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("ORIGIN_REJECTED");
    }

    @Test
    void postWithUnknownOrigin_isRejected() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://evil.example.com");
        assertThat(run(defaultConfigFilter, request).getStatus()).isEqualTo(403);
    }

    @Test
    void postWithDefaultDevOrigin_passes() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://localhost:5173");
        assertThat(run(defaultConfigFilter, request).getStatus()).isEqualTo(200);
    }

    @Test
    void postWithDefaultDevOriginLoopbackIp_passes() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://127.0.0.1:5173");
        assertThat(run(defaultConfigFilter, request).getStatus()).isEqualTo(200);
    }

    /** 项目经理裁定：Origin 在允许列表中直接放行，不再看 Sec-Fetch-Site 是否 cross-site。 */
    @Test
    void allowedOrigin_beatsCrossSiteFetchSite() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://localhost:5173");
        request.addHeader("Sec-Fetch-Site", "cross-site");
        assertThat(run(defaultConfigFilter, request).getStatus()).isEqualTo(200);
    }

    /** Origin 存在但不在允许列表：即使 Sec-Fetch-Site 是安全值也拒绝。 */
    @Test
    void unknownOriginWithSafeFetchSite_isRejected() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://evil.example.com");
        request.addHeader("Sec-Fetch-Site", "same-origin");
        assertThat(run(defaultConfigFilter, request).getStatus()).isEqualTo(403);
    }

    @Test
    void postWithSameOriginExplicitPort_passes() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://localhost:8080");
        request.setServerName("localhost");
        request.setServerPort(8080);
        assertThat(run(defaultConfigFilter, request).getStatus()).isEqualTo(200);
    }

    /** 默认端口归一化：Origin 无端口（http 默认 80）与请求端口 80 视为同源。 */
    @Test
    void postWithSameOriginImplicitDefaultPort_passes() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://localhost");
        assertThat(run(defaultConfigFilter, request).getStatus()).isEqualTo(200);
    }

    /** 同主机不同端口不是同源，也不在默认来源清单里：拒绝。 */
    @Test
    void postWithDifferentPortOnSameHost_isRejected() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://localhost:9999");
        assertThat(run(defaultConfigFilter, request).getStatus()).isEqualTo(403);
    }

    @Test
    void postWithConfiguredOrigin_passes() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "https://kb.example.com");
        assertThat(run(configuredFilter, request).getStatus()).isEqualTo(200);
    }

    /** 配置覆盖语义：CORS_ALLOWED_ORIGINS 非空时，本地开发默认来源不再放行。 */
    @Test
    void configuredOrigins_overrideDefaults() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://localhost:5173");
        assertThat(run(configuredFilter, request).getStatus()).isEqualTo(403);
    }

    /**
     * 局域网验收模式（2026-12-10，评审 F1 补充批；见《02》21.2 v3.2 注记）：
     * 启动脚本设置 CORS_ALLOWED_ORIGINS 时，值是后端默认放行的两个本机来源原样保留，
     * 再加上当时的局域网地址这一个来源。注意配置非空会覆盖默认来源，所以默认来源必须在列表里显式保留。
     */
    private final CrossSiteWriteFilter lanProfileFilter = new CrossSiteWriteFilter(
            new CorsProperties(List.of(
                    "http://localhost:5173",
                    "http://127.0.0.1:5173",
                    "http://192.168.1.50:5173")), JSON_MAPPER);

    /** 放行列表里的局域网来源：放行（即使 Sec-Fetch-Site 是 cross-site，与项目经理裁定一致）。 */
    @Test
    void postWithConfiguredLanOrigin_passes() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://192.168.1.50:5173");
        request.addHeader("Sec-Fetch-Site", "cross-site");
        assertThat(run(lanProfileFilter, request).getStatus()).isEqualTo(200);
    }

    /** 不在放行列表里的另一个局域网地址：拒绝（校验对列表外的来源照常工作）。 */
    @Test
    void postWithOtherLanOriginNotInList_isRejected() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://192.168.1.99:5173");
        assertThat(run(lanProfileFilter, request).getStatus()).isEqualTo(403);
    }

    /** 同一局域网地址换一个端口：拒绝。 */
    @Test
    void postWithConfiguredLanOriginDifferentPort_isRejected() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "http://192.168.1.50:5174");
        assertThat(run(lanProfileFilter, request).getStatus()).isEqualTo(403);
    }

    @Test
    void malformedOriginHeader_isRejected() throws ServletException, IOException {
        MockHttpServletRequest request = postRequest();
        request.addHeader("Origin", "not-a-url");
        assertThat(run(defaultConfigFilter, request).getStatus()).isEqualTo(403);
    }

    @Test
    void getAndOptions_areNotChecked() throws ServletException, IOException {
        MockHttpServletRequest get = new MockHttpServletRequest("GET", "/api/v1/system/status");
        get.addHeader("Origin", "http://evil.example.com");
        assertThat(run(defaultConfigFilter, get).getStatus()).isEqualTo(200);

        MockHttpServletRequest options = new MockHttpServletRequest("OPTIONS", PROTECTED_PATH);
        options.addHeader("Origin", "http://evil.example.com");
        assertThat(run(defaultConfigFilter, options).getStatus()).isEqualTo(200);
    }
}
