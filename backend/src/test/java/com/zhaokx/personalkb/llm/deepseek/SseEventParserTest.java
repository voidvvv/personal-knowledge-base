package com.zhaokx.personalkb.llm.deepseek;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 8.3 SSE 行解析纯函数：注释行与空行忽略、data 行取载荷、[DONE] 结束标记。
 */
class SseEventParserTest {

    @Test
    void dataLine_yieldsPayload() {
        Optional<SseEventParser.SseEvent> event = SseEventParser.parse(
                "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}");
        assertThat(event).isPresent();
        assertThat(event.get().type()).isEqualTo(SseEventParser.EventType.DATA);
        assertThat(event.get().data()).isEqualTo("{\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}");
    }

    @Test
    void doneMarker_yieldsDone() {
        Optional<SseEventParser.SseEvent> event = SseEventParser.parse("data: [DONE]");
        assertThat(event).isPresent();
        assertThat(event.get().type()).isEqualTo(SseEventParser.EventType.DONE);
    }

    @Test
    void commentLine_emptyLine_andOtherFields_areIgnored() {
        assertThat(SseEventParser.parse(": ping")).isEmpty();
        assertThat(SseEventParser.parse("")).isEmpty();
        assertThat(SseEventParser.parse("   ")).isEmpty();
        assertThat(SseEventParser.parse("event: delta")).isEmpty();
        assertThat(SseEventParser.parse("id: 42")).isEmpty();
        assertThat(SseEventParser.parse("data:[DONE]")).isPresent();
        assertThat(SseEventParser.parse(null)).isEmpty();
    }
}
