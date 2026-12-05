package com.zhaokx.personalkb.llm;

import com.zhaokx.personalkb.common.api.ErrorCode;

/**
 * LLM 网关异常：携带 7.3 的 EMBEDDING_* / LLM_* 错误码与中文消息。
 * 消息面向使用者，不包含密钥或上游原始响应。
 */
public class LlmException extends RuntimeException {

    private final ErrorCode errorCode;

    public LlmException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public LlmException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
