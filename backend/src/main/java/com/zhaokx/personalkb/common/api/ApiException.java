package com.zhaokx.personalkb.common.api;

/**
 * 业务可预期异常：携带错误码、给用户看的中文消息与可选的逐字段原因。
 * 全局异常处理把它映射为对应 HTTP 状态的统一响应体。
 */
public final class ApiException extends RuntimeException {

    private final ErrorCode errorCode;
    private final java.util.List<FieldError> details;

    public ApiException(ErrorCode code, String message) {
        this(code, message, java.util.List.of());
    }

    public ApiException(ErrorCode code, String message, java.util.List<FieldError> details) {
        super(message);
        this.errorCode = code;
        this.details = java.util.List.copyOf(details);
    }

    public ErrorCode getErrorCode() { return errorCode; }
    public java.util.List<FieldError> getDetails() { return details; }
}
