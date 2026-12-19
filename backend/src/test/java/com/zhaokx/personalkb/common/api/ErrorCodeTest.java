package com.zhaokx.personalkb.common.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 7.3 每个错误码对应正确 HTTP 状态（表驱动，等价于每个错误码一条用例）。
 */
class ErrorCodeTest {

    private static final Map<String, Integer> EXPECTED = expectedStatuses();

    @SuppressWarnings("checkstyle:MethodLength")
    private static Map<String, Integer> expectedStatuses() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("OK", 200);
        m.put("VALIDATION_FAILED", 400);
        m.put("BAD_REQUEST", 400);
        m.put("ORIGIN_REJECTED", 403);
        m.put("NOT_FOUND", 404);
        m.put("FILE_SOURCE_REVOKED", 403);
        m.put("METHOD_NOT_ALLOWED", 405);

        m.put("CATEGORY_NAME_DUPLICATE", 409);
        m.put("CATEGORY_NOT_EMPTY", 409);
        m.put("DOCUMENT_STATE_CONFLICT", 409);
        m.put("CATEGORY_VERSION_CONFLICT", 409);
        m.put("WIKI_CONFLICT", 409);
        m.put("MEMO_VERSION_CONFLICT", 409);
        m.put("MEMO_SUPERSEDE_CONFLICT", 409);
        m.put("MEMO_SUGGESTION_CONFLICT", 409);
        m.put("MEMO_SUPERSEDE_CYCLE", 409);
        m.put("MEMO_FACT_CONFLICT", 409);
        m.put("MEMO_CURRENT_VALUE_MISSING", 404);
        m.put("FILE_TOO_LARGE", 413);
        m.put("UNSUPPORTED_FILE_TYPE", 415);
        m.put("STORAGE_FULL", 507);
        // STORAGE_ERROR 兼任备忘图片同步落盘失败的响应码（20.5），以 HTTP 500 同步返回
        m.put("STORAGE_ERROR", 500);
        m.put("WEB_URL_INVALID", 422);
        m.put("WEB_URL_BLOCKED", 422);
        m.put("WEB_CONTENT_TYPE_UNSUPPORTED", 422);
        m.put("WEB_PAGE_TOO_LARGE", 422);
        // WEB_PAGE_NO_TEXT 是 7.3 异步错误码表里的值，不是 HTTP 状态码
        m.put("WEB_PAGE_NO_TEXT", 0);
        m.put("PARSE_UNSUPPORTED_FORMAT", 0);
        m.put("PARSE_ENCRYPTED_OR_CORRUPT", 0);
        m.put("PARSE_TOO_LARGE", 0);
        m.put("PARSE_TIMEOUT", 0);
        m.put("PARSE_NO_TEXT", 0);
        m.put("EMBEDDING_AUTH_ERROR", 0);
        m.put("EMBEDDING_CONTENT_FILTERED", 0);
        m.put("EMBEDDING_INPUT_TOO_LONG", 0);
        m.put("EMBEDDING_FAILED", 0);
        m.put("RATE_LIMITED", 429);
        m.put("WEB_FETCH_FAILED", 502);
        m.put("WEB_REDIRECT_TOO_MANY", 502);
        m.put("EMBEDDING_UPSTREAM_ERROR", 502);
        m.put("LLM_UPSTREAM_ERROR", 502);
        m.put("LLM_CONFIG_ERROR", 502);
        m.put("LLM_RATE_LIMITED", 503);
        m.put("WEB_FETCH_TIMEOUT", 504);
        m.put("EMBEDDING_TIMEOUT", 504);
        m.put("LLM_TIMEOUT", 504);
        m.put("INTERNAL_ERROR", 500);
        return m;
    }

    @Test
    void everyErrorCode_hasExpectedHttpStatus() {
        assertThat(ErrorCode.values()).hasSize(EXPECTED.size());
        EXPECTED.forEach((name, status) ->
                assertThat(ErrorCode.valueOf(name).getHttpStatus()).as(name).isEqualTo(status));
    }

    @Test
    void ok_hasSameNameAsCode() {
        assertThat(ErrorCode.OK.name()).isEqualTo("OK");
    }
}
