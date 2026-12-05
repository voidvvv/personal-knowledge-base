package com.zhaokx.personalkb.llm.deepseek;

import java.util.Optional;

/**
 * 8.3：SSE 行解析纯函数。输入上游的一行文本，输出 0 个或 1 个事件。
 * 负责忽略以 ":" 开头的注释行、识别 "data: [DONE]"；普通 data 行给出载荷。
 * 无状态，单测可逐行覆盖。
 */
public final class SseEventParser {

    /** 解析结果类型：DATA（普通数据行）、DONE（流结束标记）。 */
    public enum EventType { DATA, DONE }

    /** 一个已识别的事件：类型与 data 载荷。 */
    public record SseEvent(EventType type, String data) {
    }

    private SseEventParser() {
    }

    /** 解析一行；无法识别（空行、注释、event:/id: 行等）返回 empty。 */
    public static Optional<SseEvent> parse(String line) {
        if (line == null) {
            return Optional.empty();
        }
        String trimmed = line.strip();
        if (trimmed.isEmpty() || trimmed.startsWith(":")) {
            return Optional.empty();
        }
        if (trimmed.equals("data: [DONE]")) {
            return Optional.of(new SseEvent(EventType.DONE, "[DONE]"));
        }
        if (trimmed.startsWith("data:")) {
            String payload = trimmed.substring("data:".length()).strip();
            return Optional.of(new SseEvent(EventType.DATA, payload));
        }
        return Optional.empty();
    }
}
