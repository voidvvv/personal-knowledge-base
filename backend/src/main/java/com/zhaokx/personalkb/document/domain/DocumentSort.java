package com.zhaokx.personalkb.document.domain;

/**
 * 7.5 排序白名单：createdAt,desc（默认）或 createdAt,asc。
 */
public enum DocumentSort {
    CREATED_AT_DESC,
    CREATED_AT_ASC;

    public static DocumentSort from(String sortParam, DocumentSort fallback) {
        if (sortParam == null || sortParam.isBlank()) {
            return fallback;
        }
        var normalized = sortParam.trim().replace(" ", "");
        if ("createdAt,desc".equalsIgnoreCase(normalized)) {
            return CREATED_AT_DESC;
        }
        if ("createdAt,asc".equalsIgnoreCase(normalized)) {
            return CREATED_AT_ASC;
        }
        throw new IllegalArgumentException("不支持的排序: " + sortParam);
    }
}
