package com.zhaokx.personalkb.common.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 评审 M1-1 配置覆盖语义：CORS_ALLOWED_ORIGINS（app.cors.allowed-origins）非空时，
 * 本地开发默认来源不再放行，以配置为准（原来源被拒、新来源通过）。
 */
@SpringBootTest(properties = "app.cors.allowed-origins=https://kb.example.com")
class CrossSiteOriginOverrideIntegrationTest extends AbstractIntegrationTest {

    private static final String UNMAPPED_PATH = "/api/v1/not-exist";

    @Test
    void configuredConfig_postWithDevOrigin_isRejected() throws Exception {
        mockMvc.perform(post(UNMAPPED_PATH).with(remoteIp("10.5.0.1"))
                .header(HttpHeaders.ORIGIN, "http://localhost:5173"))
                .andExpect(status().isForbidden());
    }

    @Test
    void configuredConfig_postWithConfiguredOrigin_passesFilter() throws Exception {
        mockMvc.perform(post(UNMAPPED_PATH).with(remoteIp("10.5.0.2"))
                .header(HttpHeaders.ORIGIN, "https://kb.example.com"))
                .andExpect(status().isNotFound());
    }

    /** 同源判定（scheme+host+port 严格比较）在配置了来源时仍然生效。 */
    @Test
    void sameAuthority_stillWorksWhenConfigured() throws Exception {
        mockMvc.perform(post(UNMAPPED_PATH).with(remoteIp("10.5.0.3"))
                .header(HttpHeaders.ORIGIN, "http://localhost"))
                .andExpect(status().isNotFound());
    }

    private static RequestPostProcessor remoteIp(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }
}
