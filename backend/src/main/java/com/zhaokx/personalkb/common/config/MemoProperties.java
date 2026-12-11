package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 手机备忘配置（10.2 的"手机备忘"表，17.11）。图片三项见 20.11（默认值：单张 10 MB、
 * 每条 9 张、可用空间下限 1 GB）。取值范围按 10.4 在紧凑构造器里校验，
 * 越界拒绝启动（错误信息只出现变量名，不出现值）。
 */
@ConfigurationProperties(prefix = "app.memo")
public record MemoProperties(
        int maxContentChars,
        long imageMaxBytes,
        int maxImagesPerMemo,
        long imageMinFreeBytes) {

    public MemoProperties {
        if (maxContentChars <= 0) {
            throw new IllegalArgumentException("MEMO_MAX_CONTENT_CHARS 必须是正整数");
        }
        if (imageMaxBytes <= 0) {
            throw new IllegalArgumentException("MEMO_IMAGE_MAX_BYTES 必须是正整数");
        }
        if (maxImagesPerMemo <= 0) {
            throw new IllegalArgumentException("MEMO_MAX_IMAGES_PER_MEMO 必须是正整数");
        }
        if (imageMinFreeBytes <= 0) {
            throw new IllegalArgumentException("MEMO_IMAGE_MIN_FREE_BYTES 必须是正整数");
        }
    }
}
