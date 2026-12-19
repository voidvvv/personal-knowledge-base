package com.zhaokx.personalkb.common.api;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.servlet.NoHandlerFoundException;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 业务异常：错误码决定 HTTP 状态。 */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiResponse<Void>> handleApiException(ApiException ex, HttpServletRequest request) {
        return build(ex.getErrorCode(), ex.getMessage(), ex.getDetails(), request);
    }

    /** Bean Validation 校验失败：400 VALIDATION_FAILED，details 给出逐字段原因。 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        var details = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> new FieldError(fe.getField(), fe.getDefaultMessage()))
                .toList();
        return build(ErrorCode.VALIDATION_FAILED, "请求参数不合法", details, request);

    }

    /** 请求体 JSON 解析失败：400 BAD_REQUEST。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex, HttpServletRequest request) {
        log.warn("[{}] 请求体解析失败: {}", currentRequestId(request), ex.getMostSpecificCause().getMessage());
        return build(ErrorCode.BAD_REQUEST, "请求体格式错误", null, request);
    }

    /** 查询参数或路径变量类型不匹配（UUID 非法等）：400 BAD_REQUEST。 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        return build(ErrorCode.BAD_REQUEST, "参数类型不合法: " + ex.getName(), null, request);
    }


    /** 缺少必需参数：400 VALIDATION_FAILED，details 里给字段名。 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParam(MissingServletRequestParameterException ex, HttpServletRequest request) {
        var details = List.of(new FieldError(ex.getParameterName(), "缺少必需参数"));
        return build(ErrorCode.VALIDATION_FAILED, "请求参数不合法", details, request);
    }

    /** multipart 缺字段或不可解析：400 BAD_REQUEST。 */
    @ExceptionHandler({MultipartException.class, MissingServletRequestPartException.class})
    public ResponseEntity<ApiResponse<Void>> handleMultipart(Exception ex, HttpServletRequest request) {
        log.warn("[{}] multipart 请求异常: {}", currentRequestId(request), ex.getMessage());
        return build(ErrorCode.BAD_REQUEST, "文件上传请求格式错误", null, request);
    }

    /** 请求体或单文件超过大小上限：413 FILE_TOO_LARGE。 */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleMaxUpload(MaxUploadSizeExceededException ex, HttpServletRequest request) {
        return build(ErrorCode.FILE_TOO_LARGE, "文件超过大小上限", null, request);
    }

    /** HTTP 方法不支持：405 METHOD_NOT_ALLOWED。 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                                                      HttpServletRequest request) {
        return build(ErrorCode.METHOD_NOT_ALLOWED.getHttpStatus(), ErrorCode.METHOD_NOT_ALLOWED, "HTTP 方法不支持", null, request);
    }
    /** 资源不存在（含未匹配路径）：404 NOT_FOUND。 */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiResponse<Void>> handleNotFound(Exception ex, HttpServletRequest request) {
        log.warn("[{}] 资源不存在: {}", currentRequestId(request), request.getRequestURI());
        return build(ErrorCode.NOT_FOUND.getHttpStatus(), ErrorCode.NOT_FOUND, "资源不存在", null, request);
    }

    /** SSE 客户端断开后响应已不可写，不能再尝试序列化错误体。 */
    @ExceptionHandler(org.springframework.web.context.request.async.AsyncRequestNotUsableException.class)
    public void handleDisconnected(HttpServletRequest request) {
        log.debug("[{}] 客户端已断开连接", currentRequestId(request));
    }

    /** 未预期异常：500 INTERNAL_ERROR。日志记录堆栈（含请求 ID），响应里只有统一提示。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("[{}] 未预期异常", currentRequestId(request), ex);
        return build(ErrorCode.INTERNAL_ERROR.getHttpStatus(), ErrorCode.INTERNAL_ERROR, "服务器内部错误，请稍后重试", null, request);
    }

    private ResponseEntity<ApiResponse<Void>> build(ErrorCode code, String message, List<FieldError> details, HttpServletRequest request) {
        return build(code.getHttpStatus(), code, message, details, request);
    }

    private ResponseEntity<ApiResponse<Void>> build(int status, ErrorCode code, String message, List<FieldError> details,
                                                    HttpServletRequest request) {
        var body = ApiResponse.fail(code, message, details, currentRequestId(request));
        return ResponseEntity.status(status).body(body);
    }

    private static String currentRequestId(HttpServletRequest request) {
        Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
        return value == null ? "" : value.toString();
    }
}
