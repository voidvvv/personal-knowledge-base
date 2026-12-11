package com.zhaokx.personalkb.memo.domain;

/**
 * 17.4.1 排序白名单：recordedAt,desc（默认）或 recordedAt,asc。
 * 记录时间取文档表的 created_at；并列时按编号排序，翻页不重不漏。
 */
public enum MemoSort {
    RECORDED_AT_DESC,
    RECORDED_AT_ASC;

    public static MemoSort from(String sortParam, MemoSort fallback) {
        if (sortParam == null || sortParam.isBlank()) {
            return fallback;
        }
        var normalized = sortParam.trim().replace(" ", "");
        if ("recordedAt,desc".equalsIgnoreCase(normalized)) {
            return RECORDED_AT_DESC;
        }
        if ("recordedAt,asc".equalsIgnoreCase(normalized)) {
            return RECORDED_AT_ASC;
        }
        throw new IllegalArgumentException("不支持的排序: " + sortParam);
    }
}
