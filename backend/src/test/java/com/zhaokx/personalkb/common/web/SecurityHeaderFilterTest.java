package com.zhaokx.personalkb.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ServletException;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 12.4：三个安全响应头必须存在。
 */
class SecurityHeaderFilterTest {

    @Test
    void setsAllThreeSecurityHeaders() throws ServletException, IOException {
        SecurityHeaderFilter filter = new SecurityHeaderFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/system/status");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
    }
}
