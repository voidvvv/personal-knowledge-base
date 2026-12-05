package com.zhaokx.personalkb.llm;

/**
 * 用量统计（从上游最后一个数据块取用量）。
 */
public record ChatUsage(Integer promptTokens, Integer completionTokens) {
}
