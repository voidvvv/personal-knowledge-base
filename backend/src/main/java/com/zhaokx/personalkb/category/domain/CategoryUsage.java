package com.zhaokx.personalkb.category.domain;

/**
 * 知识库占用情况：文档数、备忘数与会话数，用于非空删除保护（7.4 删除规则；
 * 17.10 第 9 行：备忘数单列，文案“多少个文档、多少条备忘”，备忘也占着库不能直接删）。
 */
public record CategoryUsage(long documentCount, long memoCount, long sessionCount) {

    public boolean isNotEmpty() {
        return documentCount > 0 || memoCount > 0 || sessionCount > 0;
    }
}
