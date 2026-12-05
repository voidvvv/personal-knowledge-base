package com.zhaokx.personalkb.category.domain;

import java.util.UUID;

/**
 * 更新知识库时的持久化字段。expectedVersion 是读取时的版本号：UPDATE 带
 * WHERE version = :expectedVersion 条件（A2 乐观锁），影响行数为 0 表示并发
 * 修改冲突，服务层据此抛 409；新版本号由 SQL 生成（expectedVersion + 1）。
 */
public record CategoryUpdate(UUID id, String name, String description, int expectedVersion) {
}
