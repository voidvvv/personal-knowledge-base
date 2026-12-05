package com.zhaokx.personalkb.category.domain;

import java.util.UUID;

/**
 * 更新知识库时的持久化字段。version 是更新后的新版本号（当前版本 + 1）。
 */
public record CategoryUpdate(UUID id, String name, String description, int version) {
}
