package com.zhaokx.personalkb.system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 13.2 验收第 5 条：404 NOT_FOUND、405、429 RATE_LIMITED+Retry-After、跨站 403。
 */
class HttpErrorContractTest extends AbstractIntegrationTest {

    @Test
    void unknownPath_returns404NotFound() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/definitely-missing").with(uniqueIp("10.1.0.1"))).andExpect(status().isNotFound())
                .andReturn();
        String body = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(body).contains("\"code\":\"NOT_FOUND\"").contains("\"requestId\"");
        assertThat(result.getResponse().getHeader("X-Request-Id")).isNotNull();
    }

    @Test
    void wrongMethod_returns405() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/system/status").with(uniqueIp("10.1.0.2")))
                .andExpect(status().isMethodNotAllowed())
                .andReturn();
        String body = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(body).contains("\"code\":\"METHOD_NOT_ALLOWED\"");
    }

    @Test
    void rateLimitExceeded_returns429WithRetryAfter() throws Exception {
        MvcResult result = null;
        for (int i = 0; i < 130; i++) {
            var attempt = mockMvc.perform(get("/api/v1/system/status").with(uniqueIp("10.1.0.3"))).andReturn();
            if (attempt.getResponse().getStatus() == 429) {
                result = attempt;
                break;
            }
        }
        assertThat(result).as("130 次内应触发限流").isNotNull();
        assertThat(result.getResponse().getHeader("Retry-After")).isNotNull();
        String body = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(body).contains("\"code\":\"RATE_LIMITED\"");
    }

    @Test
    void crossSiteWrite_isRejectedWith403() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/system/status")
                        .header("Sec-Fetch-Site", "cross-site")
                        .with(uniqueIp("10.1.0.4"))).andExpect(status().isForbidden())
                .andReturn();
        String body = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(body).contains("\"code\":\"ORIGIN_REJECTED\"");
    }
    /** 每个用例用独立的模拟来源 IP，避免共享限流桶互相污染。 */
    private static org.springframework.test.web.servlet.request.RequestPostProcessor uniqueIp(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }
}
