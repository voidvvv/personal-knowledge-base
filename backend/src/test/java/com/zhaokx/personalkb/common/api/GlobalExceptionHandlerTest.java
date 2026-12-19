package com.zhaokx.personalkb.common.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;

/**
 * 每个异常类型映射到正确错误码与 HTTP 状态（直接调用 handler，等价于每个错误码一条用例）。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");

    @Test
    void disconnectedStream_resolvesToHandlerWithoutResponseBody() {
        var resolver = new org.springframework.web.method.annotation.ExceptionHandlerMethodResolver(handler.getClass());
        var method = resolver.resolveMethodByExceptionType(
                org.springframework.web.context.request.async.AsyncRequestNotUsableException.class);
        assertThat(method).isNotNull();
        assertThat(method.getReturnType()).isEqualTo(void.class);
    }

    @Test
    void apiException_mapsToItsErrorCode() {
        var ex = new ApiException(ErrorCode.RATE_LIMITED, "请求过于频繁");
        ResponseEntity<ApiResponse<Void>> result = handler.handleApiException(ex, request);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.valueOf(429));
        assertThat(result.getBody().code()).isEqualTo("RATE_LIMITED");
    }

    @Test
    void validationException_mapsToValidationFailed() {
        var binding = new org.springframework.validation.MapBindingResult(new java.util.HashMap<>(), "req");
        binding.rejectValue("name", "Size", "名称长度必须在 1 到 64 之间");
        var springEx = new MethodArgumentNotValidException(null, binding);
        ResponseEntity<ApiResponse<Void>> result = handler.handleValidation(springEx, request);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.valueOf(400));
        assertThat(result.getBody().code()).isEqualTo("VALIDATION_FAILED");
        assertThat(result.getBody().details()).isNotEmpty();
    }

    @Test
    void unreadableBody_mapsToBadRequest() {
        var httpInput = new MockHttpInputMessage(new byte[0]);
        var ex = new HttpMessageNotReadableException("bad json", httpInput);
        ResponseEntity<ApiResponse<Void>> result = handler.handleUnreadable(ex, request);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.valueOf(400));
        assertThat(result.getBody().code()).isEqualTo("BAD_REQUEST");
    }

    @Test
    void methodNotSupported_mapsTo405() {
        var ex = new HttpRequestMethodNotSupportedException("DELETE");
        ResponseEntity<ApiResponse<Void>> result = handler.handleMethodNotSupported(ex, request);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.valueOf(405));
        assertThat(result.getBody().code()).isEqualTo("METHOD_NOT_ALLOWED");
    }

    @Test
    void unexpectedException_mapsToInternalError() {
        ResponseEntity<ApiResponse<Void>> result = handler.handleUnexpected(new RuntimeException("boom"), request);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.valueOf(500));
        assertThat(result.getBody().message()).doesNotContain("boom");
    }
}
