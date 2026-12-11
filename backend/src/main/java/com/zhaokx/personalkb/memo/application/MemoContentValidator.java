package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.config.MemoProperties;
import java.util.ArrayList;
import java.util.List;

/**
 * 17.4.1 备忘正文的校验：去掉首尾空白后非空，最长 MEMO_MAX_CONTENT_CHARS 个字符。
 * 应用层的入参校验（12.1 入口校验），错误进 400 VALIDATION_FAILED 的 details。
 */
public final class MemoContentValidator {

    private final int maxContentChars;

    public MemoContentValidator(MemoProperties properties) {
        this.maxContentChars = properties.maxContentChars();
    }

    /** 校验并返回去首尾空白后的正文。不合法抛 400。 */
    public String requireValidContent(String rawContent) {
        List<FieldError> problems = new ArrayList<>();
        String content = rawContent == null ? "" : rawContent.strip();
        if (content.isEmpty()) {
            problems.add(new FieldError("content", "正文不能为空（正文和图片至少要有一样）"));
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法", problems);
        }
        if (content.length() > maxContentChars) {
            problems.add(new FieldError("content", "正文最长 " + maxContentChars + " 个字符"));
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法", problems);
        }
        return content;
    }

    /**
     * 20.5 保存（带图）：正文和图片至少要有一样；只有图片没有文字的备忘允许保存，
     * 正文存空串（标题由 MemoTitle 存"图片备忘"）。不带图片时正文必填，与 JSON 收法同一份校验。
     */
    public String requireValidContentForCreate(String rawContent, boolean hasImages) {
        List<FieldError> problems = new ArrayList<>();
        String content = rawContent == null ? "" : rawContent.strip();
        if (content.isEmpty() && !hasImages) {
            problems.add(new FieldError("content", "正文不能为空（正文和图片至少要有一样）"));
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法", problems);
        }
        if (content.length() > maxContentChars) {
            problems.add(new FieldError("content", "正文最长 " + maxContentChars + " 个字符"));
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法", problems);
        }
        return content;
    }

    /** 17.4.1：两个时间都给时，生效时间必须早于有效期至。 */
    public static void requireValidFromBeforeValidUntil(java.time.Instant validFrom,
            java.time.Instant validUntil) {
        if (validFrom != null && validUntil != null && !validFrom.isBefore(validUntil)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new FieldError("validFrom", "生效时间必须早于有效期至")));
        }
    }
}
