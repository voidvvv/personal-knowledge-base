package com.zhaokx.personalkb.document.domain;

import com.zhaokx.personalkb.common.api.ErrorCode;

/**
 * 解析失败：携带 7.3 的文档级错误码（PARSE_*）与给用户看的中文原因。
 */
public class DocumentParsingException extends RuntimeException {

    private final ErrorCode errorCode;

    public DocumentParsingException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public DocumentParsingException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
