package com.zhaokx.personalkb.common.api;

/**
 * 7.2 统一响应体。五个键始终存在（不配置"忽略 null"），
 * details 仅在校验失败时非空。
 */
public record ApiResponse<T>(
        boolean success,
        String code,
        String message,
        java.util.List<FieldError> details,
        T data,
        String requestId) {

    public static <T> ApiResponse<T> ok(T data, String requestId) {
        return new ApiResponse<>(true, ErrorCode.OK.name(), null, null, data, requestId);
    }

    public static ApiResponse<Void> fail(ErrorCode code, String message, java.util.List<FieldError> details, String requestId) {
        return new ApiResponse<>(false, code.name(), message, details, null, requestId);
    }
}
