package com.zhaokx.personalkb.category.api;

/**
 * 7.4 创建请求体：名称必填、描述可选（业务字段只有这两个，v1.1 已定）。
 */
public record CategoryCreateRequest(String name, String description) {
}
