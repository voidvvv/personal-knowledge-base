package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.config.MemoProperties;
import java.util.ArrayList;
import java.util.List;

/**
 * 17.4.1 备忘正文的校验（保存与修改同一份，修改的 content 一栏「规则同保存」）：
 * 正文（去首尾空白后）和图片至少要有一样；有图片时空正文合法（存空串，标题存"图片备忘"），
 * 没有图片时正文必填。最长 MEMO_MAX_CONTENT_CHARS 个字符。
 * 应用层的入参校验（12.1 入口校验），错误进 400 VALIDATION_FAILED 的 details。
 */
public final class MemoContentValidator {

    private final int maxContentChars;

    public MemoContentValidator(MemoProperties properties) {
        this.maxContentChars = properties.maxContentChars();
    }

    /**
     * 校验并返回去首尾空白后的正文；有图片时空正文合法（返回空串），不合法抛 400。
     * 保存看"这次请求带没带图片"，修改看"这条备忘现在有没有图片"——保存与修改同一份校验。
     */
    public String requireValidContent(String rawContent, boolean hasImages) {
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
