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

/**
 * 12.4：非 GET 校验 Sec-Fetch-Site 与 Origin；两请求头都不存在时放行。
 */
class CrossSiteWriteFilterTest {

    private final CrossSiteWriteFilter filter = new CrossSiteWriteFilter(new CorsProperties(List.of("http://localhost:5173")));

    private MockHttpServletResponse run(MockHttpServletRequest request) throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void postWithoutHeaders_passes() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/categories");
        assertThat(run(request).getStatus()).isEqualTo(200);
    }

    @Test
    void postWithCrossSiteHeader_isRejected() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/categories");
        request.addHeader("Sec-Fetch-Site", "cross-site");
        MockHttpServletResponse response = run(request);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("ORIGIN_REJECTED");
    }

    @Test
    void postWithUnknownOrigin_isRejected() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/categories");
        request.addHeader("Origin", "http://evil.example.com");
        MockHttpServletResponse response = run(request);
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    void postWithAllowedOrigin_passes() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/categories");
        request.addHeader("Origin", "http://localhost:5173");
        assertThat(run(request).getStatus()).isEqualTo(200);
    }

    @Test
    void postWithSameOrigin_passes() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/categories");
        request.addHeader("Origin", "http://localhost:8080");
        request.setServerName("localhost");
        request.setServerPort(8080);
        assertThat(run(request).getStatus()).isEqualTo(200);
    }

    @Test
    void getAndOptions_areNotChecked() throws ServletException, IOException {
        MockHttpServletRequest get = new MockHttpServletRequest("GET", "/api/v1/system/status");
        get.addHeader("Origin", "http://evil.example.com");
        assertThat(run(get).getStatus()).isEqualTo(200);

        MockHttpServletRequest options = new MockHttpServletRequest("OPTIONS", "/api/v1/categories");
        options.addHeader("Origin", "http://evil.example.com");
        assertThat(run(options).getStatus()).isEqualTo(200);
    }
}
