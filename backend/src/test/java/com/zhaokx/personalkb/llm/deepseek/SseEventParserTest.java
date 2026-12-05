package com.zhaokx.personalkb.llm.deepseek;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * F7：SSE 解析器按规范加固——冒号后空格可选、data:[DONE] 识别、多行 data 合并、
 * 注释行/其他字段行忽略、EOF flush 兜底。
 */
class SseEventParserTest {

    private static Optional<SseEventParser.SseEvent> feed(SseEventParser parser, String... lines) {
        Optional<SseEventParser.SseEvent> event = Optional.empty();
        for (String line : lines) {
            Optional<SseEventParser.SseEvent> current = parser.parse(line);
            if (current.isPresent()) {
                event = current;
            }
    }
        return event;
    }

    @Test
    void dataLine_withOrWithoutSpace_yieldsPayloadOnBlankLine() {
        SseEventParser parser = new SseEventParser();
        Optional<SseEventParser.SseEvent> event = feed(parser,
                "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}",
                "");
        assertThat(event).isPresent();
        assertThat(event.get().type()).isEqualTo(SseEventParser.EventType.DATA);
        assertThat(event.get().data()).isEqualTo("{\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}");
    }

    @Test
    void doneMarker_withoutSpace_isRecognized() {
        SseEventParser parser = new SseEventParser();
        Optional<SseEventParser.SseEvent> event = feed(parser, "data:[DONE]", "");
        assertThat(event).isPresent();
        assertThat(event.get().type()).isEqualTo(SseEventParser.EventType.DONE);
    }

    @Test
    void doneMarker_withSpace_isRecognized() {
        SseEventParser parser = new SseEventParser();
        Optional<SseEventParser.SseEvent> event = feed(parser, "data: [DONE]", "");
        assertThat(event).isPresent();
        assertThat(event.get().type()).isEqualTo(SseEventParser.EventType.DONE);
    }

    @Test
    void multiLineData_mergesIntoOneEvent() {
        SseEventParser parser = new SseEventParser();
        Optional<SseEventParser.SseEvent> event = feed(parser, "data: 第一行", "data:第二行", "");
        assertThat(event).isPresent();
        assertThat(event.get().type()).isEqualTo(SseEventParser.EventType.DATA);
        assertThat(event.get().data()).isEqualTo("第一行\n第二行");
    }

    @Test
    void comment_empty_andOtherFields_areIgnored() {
        SseEventParser parser = new SseEventParser();
        assertThat(feed(parser, ": ping", "")).isEmpty();
        assertThat(feed(parser, "event: delta", "data: {}", "")).isPresent();
        assertThat(parser.parse("id: 42")).isEmpty();
        assertThat(parser.parse("retry: 1000")).isEmpty();
        assertThat(parser.parse("   ")).isEmpty();
        assertThat(parser.parse(null)).isEmpty();
        assertThat(new SseEventParser().flush()).isEmpty();
    }

    @Test
    void eofFlush_dispatchesPendingData() {
        SseEventParser parser = new SseEventParser();
        assertThat(parser.parse("data: 结尾没有空行")).isEmpty();
        Optional<SseEventParser.SseEvent> event = parser.flush();
        assertThat(event).isPresent();
        assertThat(event.get().type()).isEqualTo(SseEventParser.EventType.DATA);
        assertThat(event.get().data()).isEqualTo("结尾没有空行");
    }
}
