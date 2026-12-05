package com.zhaokx.personalkb.system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

/**
 * 7.8 + 13.2 验收第 5 条：统一响应体 + X-Request-Id 头。
 */
class SystemStatusContractTest extends AbstractIntegrationTest {

    @Test
    void status_returnsUnifiedBody_withRequestIdHeader() throws Exception {
        var result = mockMvc.perform(get("/api/v1/system/status").with(uniqueIp("10.2.0.1"))).andExpect(status().isOk())
                .andReturn();
        var body = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        var requestId = result.getResponse().getHeader("X-Request-Id");
        assertThat(body).contains("\"success\":true").contains("\"code\":\"OK\"")
                .contains("\"chatModel\":\"deepseek-flash\"")
                .contains("\"requestId\":\"" + requestId + "\"");
        assertThat(requestId).isNotBlank();
    }

    /** springdoc 与 Boot 4.2 兼容性证据（四项验证第 4 条）。 */
    @Test
    void springdoc_isServed() throws Exception {
        mockMvc.perform(get("/v3/api-docs").with(uniqueIp("10.2.0.2")))
                .andExpect(status().isOk());
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor uniqueIp(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }
}
