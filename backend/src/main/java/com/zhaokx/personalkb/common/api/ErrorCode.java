package com.zhaokx.personalkb.common.api;

/**
 * 7.3 的全部 HTTP 状态码与业务错误码。可预期失败都映射到这里的一个值，
 * 业务代码不写裸字符串错误码。每个值携带 7.3 表格里的 HTTP 状态码。
 */
public enum ErrorCode {
    OK(200),
    VALIDATION_FAILED(400),
    BAD_REQUEST(400),
    ORIGIN_REJECTED(403),
    NOT_FOUND(404),
    METHOD_NOT_ALLOWED(405),
    CATEGORY_NAME_DUPLICATE(409),
    CATEGORY_NOT_EMPTY(409),
    DOCUMENT_STATE_CONFLICT(409),
    CATEGORY_VERSION_CONFLICT(409),
    FILE_TOO_LARGE(413),
    UNSUPPORTED_FILE_TYPE(415),
    WEB_URL_INVALID(422),
    WEB_URL_BLOCKED(422),
    WEB_CONTENT_TYPE_UNSUPPORTED(422),
    WEB_PAGE_TOO_LARGE(422),
    /** 7.3 异步错误码表（kb_document.error_code），不对应 HTTP 状态。 */
    PARSE_UNSUPPORTED_FORMAT(0),
    PARSE_ENCRYPTED_OR_CORRUPT(0),
    PARSE_TOO_LARGE(0),
    PARSE_TIMEOUT(0),
    PARSE_NO_TEXT(0),
    WEB_PAGE_NO_TEXT(0),
    EMBEDDING_AUTH_ERROR(0),
    EMBEDDING_CONTENT_FILTERED(0),
    EMBEDDING_INPUT_TOO_LONG(0),
    EMBEDDING_FAILED(0),
    STORAGE_ERROR(0),
    RATE_LIMITED(429),
    WEB_FETCH_FAILED(502),
    WEB_REDIRECT_TOO_MANY(502),
    EMBEDDING_UPSTREAM_ERROR(502),
    LLM_UPSTREAM_ERROR(502),
    LLM_CONFIG_ERROR(502),
    LLM_RATE_LIMITED(503),
    WEB_FETCH_TIMEOUT(504),
    EMBEDDING_TIMEOUT(504),
    LLM_TIMEOUT(504),
    INTERNAL_ERROR(500),
    ;
    private final int httpStatus;
    ErrorCode(int httpStatus) { this.httpStatus = httpStatus; }
    public int getHttpStatus() { return httpStatus; }
}
