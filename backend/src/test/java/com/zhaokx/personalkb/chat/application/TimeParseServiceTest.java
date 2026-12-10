package com.zhaokx.personalkb.chat.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.common.config.RagProperties;
import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.LlmException;
import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatUsage;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 17.12.1 单元层：时间解析输出的四项校验（格式不对、范围颠倒、早于下限、三种输出各一例）；
 * 词表命中判断（命中才调模型，不命中不调）。
 */
class TimeParseServiceTest {

    private static final Instant NOW =
            java.time.OffsetDateTime.parse("2026-12-10T11:30:00+08:00").toInstant();

    private static RagProperties props(boolean enabled, List<String> keywords) {
        return new RagProperties(true, 10, 5, 0.5, 0.5, 0, enabled, keywords);
    }

    /** 可编排的假网关：记录调用并返回预设应答。 */
    private static final class FakeGateway implements ChatGateway {

        int calls;
        String answer = "";
        ChatRequest lastRequest;

        @Override
        public void stream(ChatRequest request, ChatStreamListener listener) {
            calls++;
            lastRequest = request;
            listener.onDelta(answer);
            listener.onComplete(new ChatUsage(1, 1, "stop"));
        }
    }

    private static TimeParseService service(FakeGateway gateway, RagProperties properties) {
        return new TimeParseService(gateway, properties);
    }

    @Test
    void noKeyword_noModelCall_returnsNone() {
        FakeGateway gateway = new FakeGateway();
        TimeParseService.Result result = service(gateway, props(true, List.of("周")))
                .parse("入职流程是什么", List.of(), NOW);
        assertThat(gateway.calls).isZero();
        assertThat(result).isEqualTo(TimeParseService.Result.NONE);
    }

    @Test
    void keywordHit_callsModelOnce_returnsPoint() {
        FakeGateway gateway = new FakeGateway();
        gateway.answer = "{\"type\":\"point\",\"at\":\"2026-11-15\"}";
        TimeParseService.Result result = service(gateway, props(true, List.of("月")))
                .parse("上个月的时候联系人是谁", List.of(), NOW);
        assertThat(gateway.calls).isEqualTo(1);
        assertThat(result.type()).isEqualTo("point");
        // 只给日期的时间点取北京时间当天 23:59:59（“那天”含当天全部记录）
        assertThat(result.at()).isEqualTo(
                java.time.OffsetDateTime.parse("2026-11-15T23:59:59+08:00").toInstant());
    }

    @Test
    void range_datesConvertToLeftClosedRightOpen() {
        FakeGateway gateway = new FakeGateway();
        gateway.answer = "{\"type\":\"range\",\"from\":\"2026-12-01\",\"to\":\"2026-12-07\"}";
        TimeParseService.Result result = service(gateway, props(true, List.of("周")))
                .parse("上周记了什么", List.of(), NOW);
        assertThat(gateway.calls).isEqualTo(1);
        assertThat(result.type()).isEqualTo("range");
        assertThat(result.from()).isEqualTo(
                java.time.OffsetDateTime.parse("2026-12-01T00:00:00+08:00").toInstant());
        assertThat(result.to()).isEqualTo(
                java.time.OffsetDateTime.parse("2026-12-08T00:00:00+08:00").toInstant());
    }

    @Test
    void invalidJson_treatedAsFailed_withoutRetry() {
        FakeGateway gateway = new FakeGateway();
        gateway.answer = "上周记了什么";
        TimeParseService.Result result = service(gateway, props(true, List.of("周")))
                .parse("上周记了什么", List.of(), NOW);
        assertThat(gateway.calls).isEqualTo(1);
        assertThat(result).isEqualTo(TimeParseService.Result.FAILED);
        // docs/05 §2.5：解析失败与「没有时间意图」区分，UI 用 status 字段提示
        assertThat(result.status()).isEqualTo("FAILED");
    }

    @Test
    void modelFailure_treatedAsFailed() {
        TimeParseService s = new TimeParseService(new ChatGateway() {
            @Override
            public void stream(ChatRequest request, ChatStreamListener listener) {
                listener.onError(new LlmException(
                        com.zhaokx.personalkb.common.api.ErrorCode.LLM_UPSTREAM_ERROR, "上游错误"));
            }
        }, props(true, List.of("周")));
        TimeParseService.Result result = s.parse("上周记了什么", List.of(), NOW);
        assertThat(result).isEqualTo(TimeParseService.Result.FAILED);
    }

    @Test
    void crossTurnFollowUp_carriesHistoryIntoTimeParse() {
        FakeGateway gateway = new FakeGateway();
        gateway.answer = "{\"type\":\"range\",\"from\":\"2026-12-01\",\"to\":\"2026-12-07\"}";
        TimeParseService.Result result = service(gateway, props(true, List.of("周")))
                .parse("那再往前一周呢",
                        List.of(new PromptAssembler.HistoryPair("上周记了什么", "上周记了体检预约")), NOW);
        assertThat(result.type()).isEqualTo("range");
        assertThat(gateway.lastRequest).isNotNull();
        assertThat(gateway.lastRequest.turns())
                .extracting(com.zhaokx.personalkb.llm.ChatTurn::content)
                .anyMatch(content -> content.contains("上周记了什么"))
                .anyMatch(content -> content.contains("上周记了体检预约"))
                .anyMatch(content -> content.contains("那再往前一周呢"));
    }

    @Test
    void disabledFlag_skipsStep() {        FakeGateway gateway = new FakeGateway();
        TimeParseService.Result result = service(gateway, props(false, List.of("周")))
                .parse("上周记了什么", List.of(), NOW);
        assertThat(gateway.calls).isZero();
        assertThat(result).isEqualTo(TimeParseService.Result.NONE);
    }

    @Test
    void badOutputVariants_treatedAsNone() {
        FakeGateway gateway = new FakeGateway();
        TimeParseService s = service(gateway, props(true, List.of("周")));
        List.of(
                "{\"type\":\"other\"}",
                "{\"type\":\"point\"}",
                "{\"type\":\"point\",\"at\":\"2026/11/15\"}",
                "{\"type\":\"point\",\"at\":\"2026-02-30\"}",
                "{\"type\":\"point\",\"at\":\"2026-11-15T10:00+08:00\"}",
                "{\"type\":\"range\",\"from\":null,\"to\":null}",
                "{\"type\":\"range\",\"from\":\"2026-12-07\",\"to\":\"2026-12-01\"}",
                "{\"type\":\"point\",\"at\":\"1999-06-15\"}",
                "{\"type\":\"range\",\"from\":\"2026-12-01\",\"to\":\"1999-12-31\"}",
                "{}",
                "{\"type\":null,\"at\":\"2026-11-15\"}").forEach(answer -> {
            gateway.answer = answer;
            assertThat(s.parse("上周记了什么", List.of(), NOW))
                    .as("answer=" + answer)
                    .isEqualTo(TimeParseService.Result.FAILED);
        });
    }

    @Test
    void timeField_distinguishesRecordedValidEvent_andUnknownDisablesFilter() {
        FakeGateway gateway = new FakeGateway();
        TimeParseService s = service(gateway, props(true, List.of("周")));
        gateway.answer = "{\"type\":\"range\",\"from\":\"2026-12-01\",\"to\":\"2026-12-07\","
                + "\"field\":\"valid\"}";
        TimeParseService.Result valid = s.parse("上周有效的是哪条", List.of(), NOW);
        assertThat(valid.field()).isEqualTo("valid");
        assertThat(valid.isHistoryField()).isTrue();
        assertThat(valid.recordedRangeFrom()).isNull();
        assertThat(valid.validRangeFrom()).isNotNull();

        gateway.answer = "{\"type\":\"point\",\"at\":\"2026-10-01\",\"field\":\"event\"}";
        TimeParseService.Result event = s.parse("上周项目是什么时候开始的", List.of(), NOW);
        assertThat(event.field()).isEqualTo("event");
        assertThat(event.isEventField()).isTrue();
        assertThat(event.isHistoryField()).isFalse();
        assertThat(event.occurredRangeFrom()).isNotNull();
        assertThat(event.occurredRangeUntil()).isNotNull();

        // 缺事件时间：模型说 unknown 时不筛选，避免把入库时间当发生时间
        gateway.answer = "{\"type\":\"point\",\"at\":\"2026-10-01\",\"field\":\"unknown\"}";
        assertThat(s.parse("上周项目是什么时候开始的", List.of(), NOW)).isEqualTo(TimeParseService.Result.NONE);
    }

    @Test
    void sameDayDateRange_coversWholeDay() {
        FakeGateway gateway = new FakeGateway();
        gateway.answer = "{\"type\":\"range\",\"from\":\"2026-12-01\",\"to\":\"2026-12-01\"}";
        TimeParseService.Result result = service(gateway, props(true, List.of("周")))
                .parse("上周记了什么", List.of(), NOW);
        assertThat(result.type()).isEqualTo("range");
        assertThat(result.from()).isEqualTo(
                java.time.OffsetDateTime.parse("2026-12-01T00:00:00+08:00").toInstant());
        assertThat(result.to()).isEqualTo(
                java.time.OffsetDateTime.parse("2026-12-02T00:00:00+08:00").toInstant());
    }

    @Test
    void rangeWithNullFrom_upperUnbounded_ok() {
        FakeGateway gateway = new FakeGateway();
        gateway.answer = "{\"type\":\"range\",\"from\":null,\"to\":\"2026-12-07\"}";
        TimeParseService.Result result = service(gateway, props(true, List.of("月")))
                .parse("上个月之前的事", List.of(), NOW);
        assertThat(result.type()).isEqualTo("range");
        assertThat(result.from()).isNull();
        assertThat(result.to()).isEqualTo(
                java.time.OffsetDateTime.parse("2026-12-08T00:00:00+08:00").toInstant());
    }

    /**
     * 17.6.6 校验表：下限 2000-01-01 只查时间点和范围的终点，范围的起点不查——
     * “从 1999 年项目开始到现在”这类范围照常带着范围去检索，不按解析失败回退。
     */
    @Test
    void rangeFromBeforeFloor_accepted_goesToRetrievalAsRange() {
        FakeGateway gateway = new FakeGateway();
        gateway.answer = "{\"type\":\"range\",\"from\":\"1999-06-15\",\"to\":\"2026-12-07\"}";
        TimeParseService.Result result = service(gateway, props(true, List.of("年")))
                .parse("从 1999 年项目开始到现在的记录", List.of(), NOW);
        assertThat(gateway.calls).isEqualTo(1);
        assertThat(result.type()).isEqualTo("range");
        assertThat(result.from()).isEqualTo(
                java.time.OffsetDateTime.parse("1999-06-15T00:00:00+08:00").toInstant());
        assertThat(result.to()).isEqualTo(
                java.time.OffsetDateTime.parse("2026-12-08T00:00:00+08:00").toInstant());
        // 带时刻写法的起点同样不查下限
        gateway.answer = "{\"type\":\"range\",\"from\":\"1999-06-15T10:30\",\"to\":\"2026-12-07\"}";
        TimeParseService.Result datetimeResult = service(gateway, props(true, List.of("年")))
                .parse("从 1999 年项目开始到现在的记录", List.of(), NOW);
        assertThat(datetimeResult.from()).isEqualTo(
                java.time.OffsetDateTime.parse("1999-06-15T10:30:00+08:00").toInstant());
    }

    /** 2026-12-10 真实模型缺陷的防线：输出约定必须写在提示词里，缺了它真实模型每次都缺 type。 */
    @Test
    void systemPrompt_statesOutputContract() {
        String prompt = TimeParseService.TIME_PARSE_SYSTEM_PROMPT;
        // 三种形状与四个键名
        assertThat(prompt).contains("\"type\": \"none\"");
        assertThat(prompt).contains("\"type\": \"point\"");
        assertThat(prompt).contains("\"type\": \"range\"");
        assertThat(prompt).contains("type、at、from、to");
        // 日期写法的两句
        assertThat(prompt).contains("YYYY-MM-DD");
        assertThat(prompt).contains("YYYY-MM-DDTHH:mm");
        assertThat(prompt).contains("北京时间");
        assertThat(prompt).contains("不带时区后缀");
        // from/to 单头不设限与例子用真实输入包法
        assertThat(prompt).contains("null");
        assertThat(prompt).contains("<current_time>");
        assertThat(prompt).contains("<current_question>");
        // 不加围栏与不可信数据声明仍在
        assertThat(prompt).contains("围栏");
        assertThat(prompt).contains("不可信数据");
    }

    /** 围栏成对且外面没有别的文字：剥掉最外层后照常校验通过。 */
    @Test
    void fencedJson_parsesAfterStripping() {
        FakeGateway gateway = new FakeGateway();
        TimeParseService s = service(gateway, props(true, List.of("周")));
        // 带语言标签
        gateway.answer = "```json\n{\"type\":\"point\",\"at\":\"2026-11-15\"}\n```";
        TimeParseService.Result fenced = s.parse("上周记了什么", List.of(), NOW);
        assertThat(fenced.type()).isEqualTo("point");
        assertThat(fenced.at()).isEqualTo(
                java.time.OffsetDateTime.parse("2026-11-15T23:59:59+08:00").toInstant());
        // 不带语言标签
        gateway.answer = "```\n{\"type\":\"none\"}\n```";
        assertThat(s.parse("上周记了什么", List.of(), NOW).type()).isEqualTo("none");
    }

    /** 围栏不成对或围栏外有杂文字：不去动它，照旧当校验不过回退成不筛选。 */
    @Test
    void fenceWithExtraText_orBrokenFence_stillFallback() {
        FakeGateway gateway = new FakeGateway();
        TimeParseService s = service(gateway, props(true, List.of("周")));
        // 围栏前有开场白
        gateway.answer = "解析结果如下：\n```json\n{\"type\":\"point\",\"at\":\"2026-11-15\"}\n```";
        assertThat(s.parse("上周记了什么", List.of(), NOW)).isEqualTo(TimeParseService.Result.FAILED);
        // 只有开头的围栏
        gateway.answer = "```json\n{\"type\":\"point\",\"at\":\"2026-11-15\"}";
        assertThat(s.parse("上周记了什么", List.of(), NOW)).isEqualTo(TimeParseService.Result.FAILED);
        // 围栏后带尾巴文字
        gateway.answer = "```json\n{\"type\":\"point\",\"at\":\"2026-11-15\"}\n```\n以上。";
        assertThat(s.parse("上周记了什么", List.of(), NOW)).isEqualTo(TimeParseService.Result.FAILED);
    }
}
