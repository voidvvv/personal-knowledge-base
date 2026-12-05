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
                        .content("{\"categoryId\":\"" + categoryId + "\",\"title\":\"我的会话\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String body = utf8(result);
        assertThat(readJson(body, "$.success")).isEqualTo("true");
        assertThat(readJson(body, "$.data.categoryId")).isEqualTo(categoryId);
        assertThat(readJson(body, "$.data.title")).isEqualTo("我的会话");
    }

    @Test
    void create_validatesCategoryIdAndTitle() throws Exception {
        mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryId\":\"" + categoryId + "\",\"title\":\"" + "长".repeat(101) + "\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/chat/sessions").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isNotFound());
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

    private static String utf8(MvcResult result) throws java.io.IOException {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
