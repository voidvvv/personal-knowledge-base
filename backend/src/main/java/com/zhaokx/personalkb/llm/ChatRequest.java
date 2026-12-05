package com.zhaokx.personalkb.llm;

import java.util.List;

/**
 * 对话请求：提示词与历史轮次（8.3 的输入形状，M4 细化）。
 */
public record ChatRequest(String systemPrompt, List<ChatTurn> turns) {
    public ChatRequest {
    turns = List.copyOf(turns);
    }
}
