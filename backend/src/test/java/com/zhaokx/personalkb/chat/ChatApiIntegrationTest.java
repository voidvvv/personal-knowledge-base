package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.chat.support.ChatTestFixtures;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 7.7 会话端点契约：创建/详情/删除/消息分页、校验错误码、非流式入口（?stream=false）。
 */
class ChatApiIntegrationTest extends ChatIntegrationBase {

    @Autowired
    private org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Test
    void create_returns201_withSessionFields() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryIds\":[\"" + categoryId + "\"],\"title\":\"我的会话\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String body = utf8(result);
        assertThat(readJson(body, "$.success")).isEqualTo("true");
        assertThat(readJson(body, "$.data.categoryIds[0]")).isEqualTo(categoryId);
        assertThat(readJson(body, "$.data.categoryIds.length()")).isEqualTo("1");
        assertThat(readJson(body, "$.data.title")).isEqualTo("我的会话");
    }

    /** 16.11：categoryIds 数组校验（0 个、11 个、不存在的 id、重复 id 去重）。 */
    @Test
    void create_validatesCategoryIdsAndTitle() throws Exception {
        mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"categoryIds\":[]}"))
                .andExpect(status().isBadRequest());
        StringBuilder eleven = new StringBuilder("{\"categoryIds\":[");
        for (int i = 0; i < 11; i++) {
            if (i > 0) {
                eleven.append(',');
            }
            eleven.append('"').append(categoryId).append('"');
        }
        mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eleven.append("]}").toString()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryIds\":[\"" + categoryId + "\"],\"title\":\"" + "长".repeat(101) + "\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryIds\":[\"" + UUID.randomUUID() + "\"]}"))
                .andExpect(status().isNotFound());
    }

    /** 16.11：重复 id 去重（保持顺序），重复项不产生第二条绑定。 */
    @Test
    void create_deduplicatesRepeatedCategoryIds() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryIds\":[\"" + categoryId + "\",\"" + categoryId + "\"]}"))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(readJson(utf8(result), "$.data.categoryIds.length()")).isEqualTo("1");
    }

    @Test
    void getAndDelete_flow() throws Exception {
        String sid = createSession(categoryId);
        MvcResult got = mockMvc.perform(get("/api/v1/chat/sessions/" + sid).with(nextIp()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(readJson(utf8(got), "$.data.id")).isEqualTo(sid);
        mockMvc.perform(delete("/api/v1/chat/sessions/" + sid).with(nextIp()))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/chat/sessions/" + sid).with(nextIp()))
                .andExpect(status().isNotFound());
    }

    @Test
    void messagesPage_emptySession() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/chat/sessions/" + sessionId + "/messages?page=1&limit=20").with(nextIp()))
                .andExpect(status().isOk())
                .andReturn();
        String body = utf8(result);
        assertThat(readJson(body, "$.data.total")).isEqualTo("0");
        assertThat(readJson(body, "$.data.items.length()")).isEqualTo("0");
    }

    /** 8.5 非流式入口：返回完整消息（含 citations）。 */
    @Test
    void nonStream_returnsCompleteMessageWithCitations() throws Exception {
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "入职指南",
                new String[][] { { ChatTestFixtures.KEYWORD_ONBOARDING, "入职当天先到人事部报到。" } });
        MvcResult result = mockMvc.perform(post("/api/v1/chat/sessions/" + sessionId + "/messages?stream=false").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"入职流程是什么\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String body = utf8(result);
        assertThat(readJson(body, "$.data.role")).isEqualTo("ASSISTANT");
        assertThat(readJson(body, "$.data.status")).isEqualTo("COMPLETE");
        assertThat(readJson(body, "$.data.citations.length()")).isEqualTo("1");
        assertThat(readJson(body, "$.data.citations[0].rank")).isEqualTo("1");
        assertThat(readJson(body, "$.data.citations[0].documentTitle")).isEqualTo("入职指南");
        assertThat(readJson(body, "$.data.usage.promptTokens")).isNotNull();
    }

    /** docs/05 §3：零命中由服务端结束并保存，不调用生成模型（没有参考资料就不该让模型编）。 */
    @Test
    void noHit_shortCircuitsWithoutModelCall_andPersistsAnswer() throws Exception {
        // 当前会话绑定的知识库是空的，检索必然零命中
        MvcResult result = mockMvc.perform(post("/api/v1/chat/sessions/" + sessionId + "/messages?stream=false")
                        .with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"完全不存在的问题\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String body = utf8(result);
        assertThat(readJson(body, "$.data.content")).isEqualTo("知识库中未检索到相关内容");
        assertThat(readJson(body, "$.data.citations.length()")).isEqualTo("0");
        // 未调用生成模型，因此没有 usage 数字
        assertThat(body).contains("\"usage\":null");
        // 生成模型一次都没被调用（QueryRewrite 只对有历史的会话做，时间词也未命中）
        assertThat(chatGateway.calls).isEmpty();
        // 消息已落库，后续按会话分页能读到
        MvcResult page = mockMvc.perform(get("/api/v1/chat/sessions/" + sessionId + "/messages?page=1&limit=20")
                        .with(nextIp()))
                .andExpect(status().isOk()).andReturn();
        assertThat(readJson(utf8(page), "$.data.total")).isEqualTo("2");
        assertThat(readJson(utf8(page), "$.data.items[1].content")).isEqualTo("知识库中未检索到相关内容");
    }

    /** docs/05 §3：编号引用做范围校验；召回资料都保留，referenced 标出实际引用的编号。 */
    @Test
    void citations_markReferencedWithinRange_only() throws Exception {
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "入职指南",
                new String[][] {
                    {ChatTestFixtures.KEYWORD_ONBOARDING, "入职第一天先到人事部报到。"},
                    {ChatTestFixtures.KEYWORD_ONBOARDING, "入职第二周领取电脑。"}});
        chatGateway.mainAnswer.set("只引用第一段[1]；越界的[9]应被忽略。");
        MvcResult result = mockMvc.perform(post("/api/v1/chat/sessions/" + sessionId + "/messages?stream=false")
                        .with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"入职流程是什么\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String body = utf8(result);
        assertThat(readJson(body, "$.data.citations.length()")).isEqualTo("2");
        assertThat(readJson(body, "$.data.citations[0].referenced")).isEqualTo("true");
        assertThat(readJson(body, "$.data.citations[1].referenced")).isEqualTo("false");
    }

    private static String utf8(MvcResult result) throws java.io.IOException {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
