package com.zhaokx.personalkb.webingest.domain;

import com.zhaokx.personalkb.common.api.ErrorCode;

/**
 * 抓取阶段的可预期失败：携带 7.3 的提交期错误码（WEB_FETCH_FAILED、
 * WEB_FETCH_TIMEOUT、WEB_PAGE_TOO_LARGE、WEB_URL_BLOCKED 等）。
 * 应用服务把它翻译成 ApiException（提交时直接报错，不建记录）。
 */
public class PageFetchException extends RuntimeException {

    private final ErrorCode errorCode;

    public PageFetchException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public PageFetchException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
