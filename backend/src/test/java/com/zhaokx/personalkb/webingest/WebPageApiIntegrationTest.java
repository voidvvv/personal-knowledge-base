package com.zhaokx.personalkb.webingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 13.5 验收 2/3/7（API 层，真实地址段策略，不触网）：每个被拦地址一条用例，
 * 每次被拒后文档总数不变（提交时拒绝不建记录）。
 */
class WebPageApiIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final java.util.concurrent.atomic.AtomicInteger ipCounter =
            new java.util.concurrent.atomic.AtomicInteger(300);

    @Autowired
    private JdbcClient jdbcClient;

    private RequestPostProcessor nextIp() {
        String ip = "10.9." + ipCounter.getAndIncrement() + ".5";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private JsonNode post(String bodyJson, int expectedStatus) throws Exception {
        var result = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/web-pages")
                                .with(nextIp())
                                .contentType("application/json")
                                .content(bodyJson))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(expectedStatus))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode postUrl(String url, int expectedStatus, String categoryId) throws Exception {
        String body = "{\"url\":\"" + url + "\",\"categoryId\":\"" + categoryId + "\"}";
        return post(body, expectedStatus);
    }

    private long documentCount() throws Exception {
        var result = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                        "/api/v1/documents?page=1&limit=1").with(nextIp()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(200))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("total").asLong();
    }

    private String createCategory() throws Exception {
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var result = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/categories")
                                .with(nextIp())
                                .contentType("application/json")
                                .content("{\"name\":\"M3契约-" + suffix + "\", \"description\":\"M3 契约测试描述\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(201))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("id").asString();
    }

    @Test
    void acceptance2_blockedAddresses_all422WebUrlBlocked_countUnchanged() throws Exception {
        String categoryId = createCategory();
        long before = documentCount();
        var blockedUrls = java.util.List.of(
                "http://127.0.0.1/",
                "http://localhost/",
                "http://169.254.169.254/latest/meta-data/",
                "http://[::1]/",
                "http://10.0.0.1/",
                "http://2130706433/",
                "http://127.1/");
        for (String url : blockedUrls) {
            var response = postUrl(url, 422, categoryId);
            assertThat(response.path("code").asString()).isEqualTo("WEB_URL_BLOCKED");
            assertThat(documentCount()).isEqualTo(before);
        }
    }

    @Test
    void acceptance3_invalidUrls_422WebUrlInvalid() throws Exception {
        String categoryId = createCategory();
        long before = documentCount();
        var invalidUrls = java.util.List.of(
                "ftp://public.example/x",
                "file:///etc/passwd",
                "http://",
                "http://public.example:99999/",
                "http://user:pass@public.example/",
                "http://" + "a".repeat(2100) + ".com/");
        for (int i = 0; i < invalidUrls.size(); i++) {
            var response = postUrl(invalidUrls.get(i), 422, categoryId);
            assertThat(response.path("code").asString()).isEqualTo("WEB_URL_INVALID");
            assertThat(documentCount()).isEqualTo(before);
        }
    }

    @Test
    void malformedBodyAndMissingFields_rejected() throws Exception {
        var missingUrl = post("{\"categoryId\":\"" + UUID.randomUUID() + "\"}", 400);
        assertThat(missingUrl.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        var missingCategory = post("{\"url\":\"http://public.example/\"}", 400);
        assertThat(missingCategory.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        var badUuid = post("{\"url\":\"http://public.example/\",\"categoryId\":\"not-a-uuid\"}", 400);
        assertThat(badUuid.path("code").asString()).isEqualTo("BAD_REQUEST");
    }

    @Test
    void unknownCategory_404BeforeFetch() throws Exception {
        var response = postUrl("http://public.example/", 404, UUID.randomUUID().toString());
        assertThat(response.path("code").asString()).isEqualTo("NOT_FOUND");
    }
}
