package com.zhaokx.personalkb.common.api;

/**
 * 校验失败时逐字段的原因（7.2 details 数组的元素）。
 */
public record FieldError(String field, String message) {}
