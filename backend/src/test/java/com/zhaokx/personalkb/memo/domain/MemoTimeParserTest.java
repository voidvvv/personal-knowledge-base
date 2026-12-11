package com.zhaokx.personalkb.memo.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

/**
 * 17.12.1 单元：时间的换算——只给日期的按北京时间算（生效 00:00、失效 23:59:59）、
 * 带时区的原样入库、带时刻没有时区的拒绝。
 */
class MemoTimeParserTest {

    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    @Test
    void dateOnlyValidFrom_isBeijingStartOfDay() {
        Instant parsed = MemoTimeParser.parseValidFrom("2026-12-31", "validFrom");
        assertThat(parsed).isEqualTo(ZonedDateTime.of(2026, 12, 31, 0, 0, 0, 0, BEIJING).toInstant());
    }

    @Test
    void dateOnlyValidUntil_isBeijingEndOfDay() {
        Instant parsed = MemoTimeParser.parseValidUntil("2026-12-31", "validUntil");
        assertThat(parsed).isEqualTo(ZonedDateTime.of(2026, 12, 31, 23, 59, 59, 0, BEIJING).toInstant());
    }

    @Test
    void offsetDateTime_keptAsInstant() {
        Instant parsed = MemoTimeParser.parseValidUntil("2026-12-31T23:59:59+08:00", "validUntil");
        assertThat(parsed).isEqualTo(ZonedDateTime.of(2026, 12, 31, 23, 59, 59, 0, BEIJING).toInstant());
    }

    @Test
    void utcInstant_accepted() {
        Instant parsed = MemoTimeParser.parseValidFrom("2026-12-31T15:59:59Z", "validFrom");
        assertThat(parsed).isEqualTo(Instant.parse("2026-12-31T15:59:59Z"));
    }

    @Test
    void dateTimeWithoutZone_rejected() {
        assertThatThrownBy(() -> MemoTimeParser.parseValidFrom("2026-12-31T10:00:00", "validFrom"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("validFrom");
        assertThatThrownBy(() -> MemoTimeParser.parseValidUntil("2026-12-31T23:59:59.123", "validUntil"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void garbage_rejected() {
        assertThatThrownBy(() -> MemoTimeParser.parseValidUntil("月底", "validUntil"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void blank_returnsNull() {
        assertThat(MemoTimeParser.parseValidFrom(null, "validFrom")).isNull();
        assertThat(MemoTimeParser.parseValidUntil("  ", "validUntil")).isNull();
    }
}
