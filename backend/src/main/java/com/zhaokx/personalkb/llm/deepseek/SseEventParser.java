package com.zhaokx.personalkb.llm.deepseek;

import java.util.Optional;

/**
 * 8.3 上游 SSE 解析器（F7 按 WHATWG SSE 规范加固）：
 * - 注释行（以 ":" 开头）与 event:/id:/retry: 等非 data 字段行忽略；
 * - 冒号后的空格可有可无（规范：最多剥一个前导空格）；
 * - data:[DONE] 与 data: [DONE] 都识别为结束标记；
 * - 同一事件的多行 data 按规范合并成一条（以 \n 连接），在空行处分发。
 * 有状态：逐行喂入，实例不跨流复用（每条上游流一个实例）。
 */
public final class SseEventParser {

    /** 解析结果类型：DATA（普通数据行）、DONE（流结束标记）。 */
    public enum EventType { DATA, DONE }

    /** 一个已识别的事件：类型与 data 载荷。 */
    public record SseEvent(EventType type, String data) {
    }

    static final String DONE_MARKER = "[DONE]";
    private static final String DATA_FIELD = "data";
    private static final char FIELD_SEPARATOR = ':';

    private final StringBuilder dataBuffer = new StringBuilder();
    private int dataLineCount;

    /**
     * 喂入一行；事件在空行处分发（SSE 规范），其余情况返回 empty。
     * null、注释行与其他字段行不产生事件。
     */
    public Optional<SseEvent> parse(String line) {
        if (line == null) {
            return Optional.empty();
        }
        if (line.isEmpty()) {
            return dispatchIfReady();
        }
        if (line.startsWith(":")) {
            return Optional.empty();
        }
        int colon = line.indexOf(FIELD_SEPARATOR);
        String field = colon < 0 ? line : line.substring(0, colon);
        String value = colon < 0 ? "" : line.substring(colon + 1);
        if (value.startsWith(" ")) {
            value = value.substring(1);
        }
        if (!DATA_FIELD.equals(field)) {
            return Optional.empty();
        }
        if (dataLineCount > 0) {
            dataBuffer.append('\n');
        }
        dataBuffer.append(value);
        dataLineCount++;
        return Optional.empty();
    }

    /** 上游流结束时冲刷未分发的事件（EOF 前最后一条事件没有空行结尾时兜底）。 */
    public Optional<SseEvent> flush() {
        return dispatchIfReady();
    }

    private Optional<SseEvent> dispatchIfReady() {
        if (dataLineCount == 0) {
            return Optional.empty();
        }
        String merged = dataBuffer.toString();
        dataBuffer.setLength(0);
        dataLineCount = 0;
        if (DONE_MARKER.equals(merged)) {
            return Optional.of(new SseEvent(EventType.DONE, merged));
        }
        return Optional.of(new SseEvent(EventType.DATA, merged));
    }
}
