package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 手机备忘配置（10.2 的"手机备忘"表，17.11）。本批只落 MEMO_MAX_CONTENT_CHARS，
 * 其余（整理建议、图片识别）留给后面的批次。取值范围按 10.4 在紧凑构造器里校验，
 * 越界拒绝启动（错误信息只出现变量名，不出现值）。
 */
@ConfigurationProperties(prefix = "app.memo")
public record MemoProperties(
        int maxContentChars) {

    public MemoProperties {
        if (maxContentChars <= 0) {
            throw new IllegalArgumentException("MEMO_MAX_CONTENT_CHARS 必须是正整数");
        }
    }
}
