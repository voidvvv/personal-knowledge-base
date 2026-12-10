package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/**
 * 17.3 时间的口径：
 * 带时区的写法原样入库（转成世界时）；只给日期的按北京时间算——
 * 作生效时间取那天 00:00:00，作有效期至取那天 23:59:59；
 * 带时刻却没有时区的写法有歧义，拒绝。
 * 不合法时抛 IllegalArgumentException，由调用方翻译成 400 VALIDATION_FAILED。
 */
public final class MemoTimeParser {

    /** 17.3：主应用固定按北京时间算日期，不做配置项（17.11 不做成配置项的常量）。 */
    public static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private static final String TIME_HINT =
            "时间写法不合法：接受 2026-12-31 或 2026-12-31T23:59:59+08:00，带时刻必须带时区";

    private MemoTimeParser() {
    }

    /** 生效时间：只给日期时取北京时间当天 00:00:00。 */
    public static Instant parseValidFrom(String raw, String field) {
        return parse(raw, field, false);
    }

    /** 有效期至：只给日期时取北京时间当天 23:59:59。 */
    public static Instant parseValidUntil(String raw, String field) {
        return parse(raw, field, true);
    }

    private static Instant parse(String raw, String field, boolean endOfDay) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        try {
            return OffsetDateTime.parse(trimmed).toInstant();
        } catch (DateTimeParseException ignored) {
            // 不是带时区的写法，落到日期分支或拒绝
        }
        try {
            LocalDate date = LocalDate.parse(trimmed);
            return endOfDay
                    ? date.atTime(23, 59, 59).atZone(BEIJING).toInstant()
                    : date.atStartOfDay(BEIJING).toInstant();
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(field + " " + TIME_HINT);
        }
    }
}
