package com.zhaokx.personalkb.llm;

/**
 * 用量统计与结束原因（从上游最后一个数据块取用量、choices[0].finish_reason）。
 */
public record ChatUsage(Integer promptTokens, Integer completionTokens, String finishReason) {
}
