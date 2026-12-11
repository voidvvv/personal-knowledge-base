package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.chat.support.ChatTestFixtures;
import com.zhaokx.personalkb.chat.support.ScriptedChatGateway;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.llm.LlmException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 13.6 验收 1/2/3/4/6/9：SSE 事件顺序与用量、sources 只出本库切片、
 * [n] 与 sources 一一对应、查询改写回退、对话模型错误映射、自造词检索命中。
 */
class ChatStreamIntegrationTest extends ChatIntegrationBase {

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Test
    void stream_eventsOrder_sourcesScopedToOwnKb_andUsageInDone() throws Exception {
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "入职指南",
                new String[][] { { ChatTestFixtures.KEYWORD_ONBOARDING, "入职当天先到人事部报到，办理工牌与门禁。" },
                        { ChatTestFixtures.KEYWORD_MEDICAL, "入职体检在入职后一周内完成，项目包括血常规与胸片。" } });
        String otherCategoryId = createCategory("M4其他库-" + UUID.randomUUID().toString().substring(0, 8));
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(otherCategoryId), "报销手册",
                new String[][] { { ChatTestFixtures.KEYWORD_REIMBURSE, "差旅报销需要发票与审批单。" } });
        chatGateway.rewriteAnswer.set(null);

        MvcResult async = mockMvc.perform(post("/api/v1/chat/sessions/" + sessionId + "/messages").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"入职流程是什么\"}")
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
        String body = mockMvc.perform(asyncDispatch(async))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<SseEvent> events = parseEvents(body);
        assertThat(events).isNotEmpty();
        assertThat(events.getFirst().name()).isEqualTo("sources");
        assertThat(events.getLast().name()).isEqualTo("done");
        assertThat(events.stream().map(SseEvent::name).filter("delta"::equals).count()).isGreaterThan(0);
        List<String> names = events.stream().map(SseEvent::name).toList();
        int deltaStart = names.indexOf("delta");
        int doneIndex = names.indexOf("done");
        assertThat(deltaStart).isGreaterThan(0);
        assertThat(doneIndex).isEqualTo(names.size() - 1);
        assertThat(names.subList(deltaStart, doneIndex)).containsOnly("delta");
    }

    @Test
    void sources_containsOnlyCurrentKbChunks_withRankMapping() throws Exception {
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "入职指南",
                new String[][] { { ChatTestFixtures.KEYWORD_ONBOARDING, "入职当天先到人事部报到。" } });
        String otherCategoryId = createCategory("M4其他库-" + UUID.randomUUID().toString().substring(0, 8));
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(otherCategoryId), "报销手册",
                new String[][] { { ChatTestFixtures.KEYWORD_REIMBURSE, "差旅报销需要发票。" } });
        String body = askAndCollect("入职流程是什么");
        List<SseEvent> events = parseEvents(body);
        SseEvent sources = events.getFirst();
        assertThat(sources.name()).isEqualTo("sources");
        String sourcesJson = sources.data();
        assertThat(readJson(sourcesJson, "$.sources.length()")).isEqualTo("1");
        assertThat(readJson(sourcesJson, "$.sources[0].rank")).isEqualTo("1");
        assertThat(readJson(sourcesJson, "$.sources[0].documentTitle")).isEqualTo("入职指南");
        assertThat(readJson(sourcesJson, "$.sources[0].content")).contains("人事部");
        // F10：sources 事件项按 7.7 形状，不带 headingPath
        assertThat(sourcesJson).doesNotContain("headingPath");
        assertThat(sourcesJson).doesNotContain("报销");
        // 回答（回显 final user message）包含 [1] 引用标记，与 sources 序号对应
        String answer = String.join("", events.stream()
                .filter(e -> e.name().equals("delta"))
                .map(SseEvent::data)
                .map(d -> readJson(d, "$.text"))
                .toList());
        assertThat(answer).contains("[1]");
        String doneData = events.getLast().data();
        assertThat(readJson(doneData, "$.usage.promptTokens")).isNotNull();
        assertThat(readJson(doneData, "$.truncated")).isEqualTo("false");
        assertThat(readJson(doneData, "$.finishReason")).isEqualTo("stop");
    }

    /** 验收 4：多轮追问——第二条问题带历史触发改写；改写失败时回退原问题且来源仍正确。 */
    @Test
    void followUpQuestion_rewriteFails_fallsBackToOriginalQuestion() throws Exception {
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "入职指南",
                new String[][] { { ChatTestFixtures.KEYWORD_ONBOARDING, "入职当天先到人事部报到。" },
                        { ChatTestFixtures.KEYWORD_MEDICAL, "入职体检项目包括血常规。" } });
        askAndCollect("入职流程是什么");
        chatGateway.calls.clear();
        chatGateway.failRewriteCall = true;
        String body = askAndCollect("那体检需要预约吗");
        List<SseEvent> events = parseEvents(body);
        assertThat(events.getLast().name()).isEqualTo("done");
        String sourcesJson = events.getFirst().data();
        assertThat(events.getFirst().name()).isEqualTo("sources");
        assertThat(readJson(sourcesJson, "$.sources[0].content")).contains("体检");
        // 本轮调用 = 改写（失败）+ 主回答
        assertThat(chatGateway.calls).hasSize(2);
        assertThat(ScriptedChatGateway.isRewriteCall(chatGateway.calls.getFirst())).isTrue();
    }

    /** 验收 6：401/429/500 → error 事件分别带 LLM_CONFIG_ERROR / LLM_RATE_LIMITED / LLM_UPSTREAM_ERROR。 */
    @Test
    void llmErrors_mapToErrorEvents() throws Exception {
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "入职指南",
                new String[][] { { ChatTestFixtures.KEYWORD_ONBOARDING, "入职当天先到人事部报到。" } });
        assertErrorEvent(new LlmException(ErrorCode.LLM_CONFIG_ERROR, "鉴权失败"), ErrorCode.LLM_CONFIG_ERROR.name());
        assertErrorEvent(new LlmException(ErrorCode.LLM_RATE_LIMITED, "限流"), ErrorCode.LLM_RATE_LIMITED.name());
        assertErrorEvent(new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, "上游错误"), ErrorCode.LLM_UPSTREAM_ERROR.name());
    }

    private void assertErrorEvent(LlmException error, String expectedCode) throws Exception {
        chatGateway.nextError.set(error);
        String body = askAndCollect("入职流程是什么");
        List<SseEvent> events = parseEvents(body);
        assertThat(events.getFirst().name()).isEqualTo("sources");
        SseEvent errorEvent = events.getLast();
        assertThat(errorEvent.name()).isEqualTo("error");
        assertThat(readJson(errorEvent.data(), "$.code")).isEqualTo(expectedCode);
        assertThat(readJson(errorEvent.data(), "$.message")).isNotNull();
        assertThat(readJson(errorEvent.data(), "$.requestId")).isNotNull();
        // 落库：助手消息状态 ERROR，不参与后续历史
        String sessionIdUrl = "/api/v1/chat/sessions/" + sessionId + "/messages?page=1&limit=50";
        MvcResult page = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .get(sessionIdUrl).with(nextIp()))
                .andExpect(status().isOk())
                .andReturn();
        String pageJson = page.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(readJson(pageJson, "$.data.items[-1:].status")).contains("ERROR");
    }

    /** 验收 9：自造词文档在 X 命中（检索层面），在 Y 未命中且 prompt 无参考资料。 */
    @Test
    void coinedTerm_hitsInKbX_missesInKbY() throws Exception {
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "星象手册",
                new String[][] { { ChatTestFixtures.KEYWORD_COIN, "繁星斗数是一种记录星象的计数法，见于本馆特藏。" } });
        String bodyX = askAndCollect("什么是繁星斗数");
        List<SseEvent> eventsX = parseEvents(bodyX);
        assertThat(eventsX.getFirst().name()).isEqualTo("sources");
        assertThat(readJson(eventsX.getFirst().data(), "$.sources.length()")).isEqualTo("1");
        assertThat(readJson(eventsX.getFirst().data(), "$.sources[0].documentTitle")).isEqualTo("星象手册");
        // KB Y：没有这篇文档
        chatGateway.calls.clear();
        String yCategoryId = createCategory("M4空库-" + UUID.randomUUID().toString().substring(0, 8));
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(yCategoryId), "报销手册",
                new String[][] { { ChatTestFixtures.KEYWORD_REIMBURSE, "差旅报销需要发票。" } });
        String ySessionId = createSession(yCategoryId);
        String bodyY = askInSession(ySessionId, "什么是繁星斗数");
        List<SseEvent> eventsY = parseEvents(bodyY);
        assertThat(readJson(eventsY.getFirst().data(), "$.sources.length()")).isEqualTo("0");
        // docs/05 §3：零命中由服务端直接结束并保存，不再把「没有找到资料」的占位 prompt 交给模型回显
        String answerEcho = String.join("", eventsY.stream()
                .filter(e -> e.name().equals("delta"))
                .map(SseEvent::data)
                .map(d -> readJson(d, "$.text"))
                .toList());
        assertThat(answerEcho).contains("知识库中未检索到相关内容");
        assertThat(chatGateway.calls).isEmpty();
    }

    private String askAndCollect(String question) throws Exception {
        return askInSession(sessionId, question);
    }

    private String askInSession(String sid, String question) throws Exception {
        MvcResult async = mockMvc.perform(post("/api/v1/chat/sessions/" + sid + "/messages").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"" + question + "\"}")
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
        return mockMvc.perform(asyncDispatch(async))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** SSE 文本 → 事件列表（event:/data: 成对；注释行忽略）。 */
    private static List<SseEvent> parseEvents(String body) {
        List<SseEvent> events = new ArrayList<>();
        String currentName = null;
        for (String line : body.split("\n")) {
            if (line.startsWith("event:")) {
                currentName = line.substring("event:".length()).strip();
            } else if (line.startsWith("data:")) {
                events.add(new SseEvent(currentName, line.substring("data:".length()).strip()));
                currentName = null;
            }
        }
        return events;
    }

    private record SseEvent(String name, String data) {
    }
}
