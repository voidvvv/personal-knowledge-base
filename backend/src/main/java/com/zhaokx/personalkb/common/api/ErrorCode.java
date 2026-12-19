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
    FILE_SOURCE_REVOKED(403),
    METHOD_NOT_ALLOWED(405),
    CATEGORY_NAME_DUPLICATE(409),
    CATEGORY_NOT_EMPTY(409),
    DOCUMENT_STATE_CONFLICT(409),
    CATEGORY_VERSION_CONFLICT(409),
    WIKI_CONFLICT(409),
    /** 7.3 v3 修订：备忘接口的三个 409（17.4）。 */
    MEMO_VERSION_CONFLICT(409),
    MEMO_SUPERSEDE_CONFLICT(409),
    MEMO_SUGGESTION_CONFLICT(409),
    /** docs/05 §2.1–§2.4：归档/清除正文冲突、传递成环、事实单值区间冲突、当前值缺失。 */
    MEMO_SUPERSEDE_CYCLE(409),
    MEMO_FACT_CONFLICT(409),
    MEMO_CURRENT_VALUE_MISSING(404),
    FILE_TOO_LARGE(413),
    UNSUPPORTED_FILE_TYPE(415),
    WEB_URL_INVALID(422),
    WEB_URL_BLOCKED(422),
    WEB_CONTENT_TYPE_UNSUPPORTED(422),
    WEB_PAGE_TOO_LARGE(422),
    /**
     * 20.5 磁盘满的应对：可用空间低于 MEMO_IMAGE_MIN_FREE_BYTES 时提交被拒（新错误码）。
     */
    STORAGE_FULL(507),
    /** 7.3 异步错误码表（kb_document.error_code）。以下不对应 HTTP 状态，备忘图片同步落盘失败除外（STORAGE_ERROR 以 HTTP 500 同步返回，见 20.5）。 */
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
    STORAGE_ERROR(500),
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
