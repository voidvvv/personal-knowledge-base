package com.zhaokx.personalkb.category.domain;

/**
 * 知识库占用情况：文档数与会话数，用于非空删除保护（7.4 删除规则）。
 */
public record CategoryUsage(long documentCount, long sessionCount) {

    public boolean isNotEmpty() {
        return documentCount > 0 || sessionCount > 0;
    }
}
