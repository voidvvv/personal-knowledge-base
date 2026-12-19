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
 * 16.11 对话页多选知识库（后端）：双库检索统一排序并带库名引用、跨库去重、
 * 删除知识库只级联删绑定（会话、消息、引用保留，绑定数 0 拒绝提问）。
 */
class ChatMultiCategoryIntegrationTest extends ChatIntegrationBase {

    @Autowired
    private org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Test
    void twoCategorySession_retrievesFromBoth_andCitesWithCategoryName() throws Exception {
        String catB = createCategory("M4测试库-" + UUID.randomUUID().toString().substring(0, 8));
        UUID catAId = UUID.fromString(categoryId);
        UUID catBId = UUID.fromString(catB);
        ChatTestFixtures.seedDocument(jdbc, catAId, "甲库文档",
                new String[][] { { ChatTestFixtures.KEYWORD_ONBOARDING, "甲库的入职内容。" } });
        ChatTestFixtures.seedDocument(jdbc, catBId, "乙库文档",
                new String[][] { { ChatTestFixtures.KEYWORD_ONBOARDING, "乙库的入职内容。" } });
        String session = createSession(categoryId, catB);

        MvcResult result = mockMvc.perform(post("/api/v1/chat/sessions/" + session + "/messages?stream=false")
                        .with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"入职流程是什么\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String body = utf8(result);
        assertThat(readJson(body, "$.data.citations.length()")).isEqualTo("2");
        assertThat(jsonPathValues(body, "$.data.citations[*].documentTitle"))
                .containsExactlyInAnyOrder("甲库文档", "乙库文档");
        assertThat(jsonPathValues(body, "$.data.citations[*].categoryName"))
                .containsExactlyInAnyOrder(nameOf(catAId), nameOf(catBId));
    }

    /** 16.9：内容完全相同的切片跨库去重（保留相似度最高的一个，并列按 id 升序）。 */
    @Test
    void identicalContentAcrossCategories_deduplicatesToOne() throws Exception {
        String catB = createCategory("M4测试库-" + UUID.randomUUID().toString().substring(0, 8));
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "甲库文档",
                new String[][] { { ChatTestFixtures.KEYWORD_ONBOARDING, "完全相同的入职内容。" } });
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(catB), "乙库文档",
                new String[][] { { ChatTestFixtures.KEYWORD_ONBOARDING, "完全相同的入职内容。" } });
        String session = createSession(categoryId, catB);

        MvcResult result = mockMvc.perform(post("/api/v1/chat/sessions/" + session + "/messages?stream=false")
                        .with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"入职流程是什么\"}"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(readJson(utf8(result), "$.data.citations.length()")).isEqualTo("1");
    }

    /**
     * FR-A4 v2 / 16.11：删除知识库只级联删绑定行，会话、消息、引用保留；
     * 绑定数收窄到 0 后拒绝提问（VALIDATION_FAILED）。
     */
    @Test
    void deleteCategory_keepsSessionButRemovesBinding_andRejectsQuestion() throws Exception {
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "入职指南",
                new String[][] { { ChatTestFixtures.KEYWORD_ONBOARDING, "入职当天先到人事部报到。" } });
        MvcResult first = mockMvc.perform(post("/api/v1/chat/sessions/" + sessionId + "/messages?stream=false")
                        .with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"入职流程是什么\"}"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(readJson(utf8(first), "$.data.citations.length()")).isEqualTo("1");
        String nameBeforeDelete = nameOf(UUID.fromString(categoryId));

        mockMvc.perform(delete("/api/v1/categories/" + categoryId + "?force=true")
                .param("confirmation", impactToken("/api/v1/categories/" + categoryId)).with(nextIp()))
                .andExpect(status().isOk());

        MvcResult sessionAfter = mockMvc.perform(get("/api/v1/chat/sessions/" + sessionId).with(nextIp()))
                .andExpect(status().isOk())
                .andReturn();
        String sessionBody = utf8(sessionAfter);
        assertThat(readJson(sessionBody, "$.data.categoryIds.length()")).isEqualTo("0");
        Integer bindings = jdbc.sql("""
                        SELECT count(*) FROM chat_session_category WHERE session_id = :sessionId
                        """)
                .param("sessionId", java.util.UUID.fromString(sessionId))
                .query(Integer.class)
                .single();
        assertThat(bindings).isZero();

        mockMvc.perform(post("/api/v1/chat/sessions/" + sessionId + "/messages?stream=false")
                        .with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"还能回答吗\"}"))
                .andExpect(status().isBadRequest());

        MvcResult messages = mockMvc.perform(get("/api/v1/chat/sessions/" + sessionId + "/messages?page=1&limit=20")
                        .with(nextIp()))
                .andExpect(status().isOk())
                .andReturn();
        String messagesBody = utf8(messages);
        assertThat(readJson(messagesBody, "$.data.total")).isEqualTo("2");
        assertThat(readJson(messagesBody, "$.data.items[1].citations[0].categoryName"))
                .isEqualTo(nameBeforeDelete);
    }

    private String nameOf(UUID categoryId) {
        return jdbc.sql("SELECT name FROM kb_category WHERE id = :id")
                .param("id", categoryId)
                .query(String.class)
                .single();
    }

    @SuppressWarnings("unchecked")
    private java.util.List<String> jsonPathValues(String json, String path) {
        return com.jayway.jsonpath.JsonPath.read(json, path);
    }

    private static String utf8(MvcResult result) throws java.io.IOException {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
