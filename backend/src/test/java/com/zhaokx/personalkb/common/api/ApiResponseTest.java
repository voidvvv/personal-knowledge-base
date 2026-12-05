package com.zhaokx.personalkb.common.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 7.2 统一响应体：序列化结果五个键始终存在（null 不省略），与契约完全一致。
 */
class ApiResponseTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void successBody_hasAllFiveKeys() {
        ApiResponse<String> body = ApiResponse.ok("data", "rid-1");
        String json = mapper.writeValueAsString(body);
        assertThat(json).contains("\"success\":true");
        assertThat(json).contains("\"code\":\"OK\"");
        assertThat(json).contains("\"message\":null");
        assertThat(json).contains("\"details\":null");
        assertThat(json).contains("\"data\":\"data\"");
        assertThat(json).contains("\"requestId\":\"rid-1\"");
    }

    @Test
    void failureBody_hasNullDataAndDetails() {
        ApiResponse<Void> body = ApiResponse.fail(ErrorCode.NOT_FOUND, "资源不存在", null, "rid-2");
        String json = mapper.writeValueAsString(body);
        assertThat(json).contains("\"success\":false");
        assertThat(json).contains("\"code\":\"NOT_FOUND\"");
        assertThat(json).contains("\"data\":null");
    }

}
