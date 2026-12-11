package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 里程碑六图片识别（17.9 / 17.11）的配置。与 {@link MemoProperties} 分开，
 * 不改动里程碑四/五已经验收的备忘配置形状。
 *
 * <p>文档已裁决的项：总开关 {@code MEMO_IMAGE_RECOGNITION_ENABLED} 默认 true、
 * 视觉模型 {@code MEMO_VISION_MODEL} 默认 glm-4.1v-thinking-flash（D35 关闭，17.14）。
 * 文档没有给默认值、由本批按 17.9.3「重试一次 + 巡检重置」确定的项：
 * 单次调用超时 {@code MEMO_VISION_TIMEOUT_SECONDS}（默认 60 秒，实测单张约 4 秒）、
 * 认领超时 {@code MEMO_IMAGE_RECOGNITION_CLAIM_TIMEOUT_SECONDS}（默认 300 秒）、
 * 巡检间隔 {@code MEMO_IMAGE_RECOGNITION_INSPECTION_INTERVAL_MS}（默认 300000 毫秒）。
 * 孤儿清扫的宽限期与频率同样未在文档给数，取保守值并可用配置关闭。
 *
 * <p>取值范围按 10.4 在紧凑构造器里校验，越界拒绝启动（错误信息只出现变量名）。
 */
@ConfigurationProperties(prefix = "app.memo.vision")
public record MemoVisionProperties(
        boolean enabled,
        String model,
        int timeoutSeconds,
        int claimTimeoutSeconds,
        long inspectionIntervalMs,
        boolean orphanCleanupEnabled,
        int orphanGraceHours,
        long orphanCleanupIntervalMs,
        long orphanCleanupInitialDelayMs) {

    public MemoVisionProperties {
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("MEMO_VISION_MODEL 不能为空");
        }
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("MEMO_VISION_TIMEOUT_SECONDS 必须是正整数");
        }
        if (claimTimeoutSeconds <= 0) {
            throw new IllegalArgumentException(
                    "MEMO_IMAGE_RECOGNITION_CLAIM_TIMEOUT_SECONDS 必须是正整数");
        }
        if (inspectionIntervalMs <= 0) {
            throw new IllegalArgumentException(
                    "MEMO_IMAGE_RECOGNITION_INSPECTION_INTERVAL_MS 必须是正整数");
        }
        if (orphanGraceHours <= 0) {
            throw new IllegalArgumentException("MEMO_IMAGE_ORPHAN_GRACE_HOURS 必须是正整数");
        }
        if (orphanCleanupIntervalMs <= 0) {
            throw new IllegalArgumentException("MEMO_IMAGE_ORPHAN_CLEANUP_INTERVAL_MS 必须是正整数");
        }
        if (orphanCleanupInitialDelayMs < 0) {
            throw new IllegalArgumentException(
                    "MEMO_IMAGE_ORPHAN_CLEANUP_INITIAL_DELAY_MS 必须是非负整数");
        }
    }
}
