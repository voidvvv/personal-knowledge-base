package com.zhaokx.personalkb.common.util;

/**
 * 12.2：LIKE/ILIKE 查询的通配符转义：反斜杠翻倍，% 和 _ 前加反斜杠。
 * Postgres LIKE 的默认转义字符是反斜杠，SQL 无需显式 ESCAPE 子句。
 */
public final class SqlLikeEscaper {

    private SqlLikeEscaper() {
    }

    public static String escape(String input) {
        return input.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
