package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 会话配置（10.2 CHAT_*）。单问字符上限与带入 prompt 的历史轮数。
 */
@ConfigurationProperties(prefix = "app.chat")
public record ChatProperties(
        int historyRounds,
        int maxQuestionChars,
        int sessionRetentionDays) {

    public ChatProperties {
        if (historyRounds < 0 || maxQuestionChars < 1) {
            throw new IllegalArgumentException("CHAT_HISTORY_ROUNDS 必须非负；CHAT_MAX_QUESTION_CHARS 必须为正");
        }
        if (sessionRetentionDays < 0) {
            throw new IllegalArgumentException("CHAT_SESSION_RETENTION_DAYS 不能为负");
        }
    }
}
