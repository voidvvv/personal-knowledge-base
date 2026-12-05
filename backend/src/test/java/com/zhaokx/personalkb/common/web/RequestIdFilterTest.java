package com.zhaokx.personalkb.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ServletException;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 请求 ID：合法则沿用、非法则重新生成、响应头与 MDC 均写入、请求后清理 MDC。
 */
class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    private MockHttpServletResponse run(MockHttpServletRequest request) throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void reusesIncomingValidRequestId() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/system/status");
        request.addHeader("X-Request-Id", "0f3c9a6e-5b2a-4c17-9a51-8f6e2d3b7a10");
        MockHttpServletResponse response = run(request);
        assertThat(response.getHeader("X-Request-Id")).isEqualTo("0f3c9a6e-5b2a-4c17-9a51-8f6e2d3b7a10");
    }

    @Test
    void generatesRequestId_whenAbsentOrInvalid() throws ServletException, IOException {
        MockHttpServletRequest absent = new MockHttpServletRequest("GET", "/api/v1/system/status");
        assertThat(run(absent).getHeader("X-Request-Id")).hasSize(36);

        MockHttpServletRequest invalid = new MockHttpServletRequest("GET", "/api/v1/system/status");
        invalid.addHeader("X-Request-Id", "bad id with spaces");
        assertThat(run(invalid).getHeader("X-Request-Id")).hasSize(36);
    }

    @Test
    void setsAndClearsMdcRequestId() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/system/status");
        String[] observed = new String[1];
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> observed[0] = MDC.get("requestId"));
        assertThat(observed[0]).isNotBlank();
        assertThat(MDC.get("requestId")).isNull();
    }
}
