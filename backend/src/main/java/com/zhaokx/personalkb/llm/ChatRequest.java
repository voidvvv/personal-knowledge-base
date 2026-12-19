package com.zhaokx.personalkb.llm;

import java.util.List;

/**
 * 对话请求：提示词与历史轮次（8.3 的输入形状，M4 细化）；maxOutputTokens 为空时沿用全局配置。
 */
public record ChatRequest(String systemPrompt, List<ChatTurn> turns, Integer maxOutputTokens) {
    public ChatRequest(String systemPrompt, List<ChatTurn> turns) {
        this(systemPrompt, turns, null);
    }

    public ChatRequest {
        turns = List.copyOf(turns);
    }
}
