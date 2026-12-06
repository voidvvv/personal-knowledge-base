package com.zhaokx.personalkb.category.api;

/**
 * 7.4 创建请求体：名称必填、描述必填（v2 修订，16.10；v1.1 时描述可选）。
 */
public record CategoryCreateRequest(String name, String description) {
}
