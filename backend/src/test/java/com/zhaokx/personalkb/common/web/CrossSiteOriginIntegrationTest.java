package com.zhaokx.personalkb.common.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 10.2 回填与评审 M1-1：默认配置下本地开发默认放行来源生效。
 * 用不存在的路径区分"过滤器放行"与"过滤器拒绝"：放行 → 后续 404 NOT_FOUND；
 * 拒绝 → 过滤器直接 403 ORIGIN_REJECTED。
 */
class CrossSiteOriginIntegrationTest extends AbstractIntegrationTest {

    private static final String UNMAPPED_PATH = "/api/v1/not-exist";

    @Test
    void defaultConfig_postWithDevOrigin_passesFilter() throws Exception {
        mockMvc.perform(post(UNMAPPED_PATH).with(remoteIp("10.4.0.1"))
                .header(HttpHeaders.ORIGIN, "http://localhost:5173"))
                .andExpect(status().isNotFound());
    }

    @Test
    void defaultConfig_postWithLoopbackIpOrigin_passesFilter() throws Exception {
        mockMvc.perform(post(UNMAPPED_PATH).with(remoteIp("10.4.0.2"))
                .header(HttpHeaders.ORIGIN, "http://127.0.0.1:5173"))
                .andExpect(status().isNotFound());
    }

    /** 项目经理裁定：Origin 在允许列表时不再检查 Sec-Fetch-Site。 */
    @Test
    void defaultConfig_postWithAllowedOriginAndCrossSiteFetchSite_passes() throws Exception {
        mockMvc.perform(post(UNMAPPED_PATH).with(remoteIp("10.4.0.3"))
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header("Sec-Fetch-Site", "cross-site"))
                .andExpect(status().isNotFound());
    }

    @Test
    void defaultConfig_postWithForeignOrigin_isRejectedWith403() throws Exception {
        var result = mockMvc.perform(post(UNMAPPED_PATH).with(remoteIp("10.4.0.4"))
                .header(HttpHeaders.ORIGIN, "http://evil.example.com"))
                .andExpect(status().isForbidden()).andReturn();
        var body = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(body).contains("ORIGIN_REJECTED");
    }

    private static RequestPostProcessor remoteIp(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }
}
