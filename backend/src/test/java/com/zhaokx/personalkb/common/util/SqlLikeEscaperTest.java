package com.zhaokx.personalkb.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 12.2 LIKE 通配符转义。反斜杠在源码里用 (char) 92 构造，避免转义层干扰。
 */
class SqlLikeEscaperTest {

    private static final String BS = String.valueOf((char) 92);

    @Test
    void escape_backslashIsDoubled() {
        assertThat(SqlLikeEscaper.escape("a" + BS + "b")).isEqualTo("a" + BS + BS + "b");
    }

    @Test
    void escape_percentIsEscaped() {
        assertThat(SqlLikeEscaper.escape("50%off")).isEqualTo("50" + BS + "%off");
    }

    @Test
    void escape_underscoreIsEscaped() {
        assertThat(SqlLikeEscaper.escape("a_b")).isEqualTo("a" + BS + "_b");
    }

    @Test
    void escape_plainTextUnchanged() {
        assertThat(SqlLikeEscaper.escape("普通文本")).isEqualTo("普通文本");
    }

    @Test
    void escape_mixedInput() {
        assertThat(SqlLikeEscaper.escape("a" + BS + "b%c_d"))
                .isEqualTo("a" + BS + BS + "b" + BS + "%c" + BS + "_d");
    }
}
