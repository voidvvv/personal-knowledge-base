package com.zhaokx.personalkb.llm;

/**
 * 一轮消息：USER 或 ASSISTANT。
 */
public record ChatTurn(Role role, String content) {

    public enum Role { USER, ASSISTANT }
}
