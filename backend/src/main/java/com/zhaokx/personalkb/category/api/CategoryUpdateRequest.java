package com.zhaokx.personalkb.category.api;

/**
 * 7.4 更新请求体。version 可选：携带时做乐观锁校验，不一致返回 409。
 */
public record CategoryUpdateRequest(String name, String description, Integer version) {
}
