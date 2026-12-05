package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.chat.support.ChatTestFixtures;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * F11：CHAT_HISTORY_ROUNDS 轮数上限——超过上限的旧轮次不再进入 prompt。
 * 配置 app.chat.history-rounds=2：发 5 轮后，第 5 轮的模型调用只带最近 2 轮历史 + 当前问题。
 */
@SpringBootTest(properties = "app.chat.history-rounds=2")
class ChatHistoryRoundsIntegrationTest extends ChatIntegrationBase {

    private static final String[] QUESTIONS = {"问题一", "问题二", "问题三", "问题四", "问题五"};

    @Autowired
    private JdbcClient jdbc;

    @Test
    void historyRounds_promptCarriesOnlyTheLastNRounds() throws Exception {
        ChatTestFixtures.seedDocument(jdbc, UUID.fromString(categoryId), "入职指南",
                new String[][] {{ChatTestFixtures.KEYWORD_ONBOARDING, "入职当天先到人事部报到。"}});
        for (String question : QUESTIONS) {
            mockMvc.perform(post("/api/v1/chat/sessions/" + sessionId + "/messages").with(nextIp())
                            .contentType(MediaType.APPLICATION_JSON)
                            .param("stream", "false")
                            .content("{\"question\":\"" + question + "\"}"))
                    .andExpect(status().isOk());
        }
        assertLastCallHasLastTwoRoundsOnly();
    }

    private void assertLastCallHasLastTwoRoundsOnly() {
        var last = chatGateway.calls.getLast();
        org.assertj.core.api.Assertions.assertThat(last.turns()).hasSize(5);
        // 第 5 轮时带的历史是第 3、4 两轮（historyRounds=2），第 1、2 轮被截掉
        assertThat(last.turns().get(0).role()).isEqualTo(com.zhaokx.personalkb.llm.ChatTurn.Role.USER);
        assertThat(last.turns().get(0).content()).contains("问题三");
        assertThat(last.turns().get(1).role()).isEqualTo(com.zhaokx.personalkb.llm.ChatTurn.Role.ASSISTANT);
        assertThat(last.turns().get(1).content()).contains("问题三");
        assertThat(last.turns().get(2).role()).isEqualTo(com.zhaokx.personalkb.llm.ChatTurn.Role.USER);
        assertThat(last.turns().get(2).content()).contains("问题四");
        assertThat(last.turns().get(3).role()).isEqualTo(com.zhaokx.personalkb.llm.ChatTurn.Role.ASSISTANT);
        assertThat(last.turns().get(3).content()).contains("问题四");
        assertThat(last.turns().get(4).role()).isEqualTo(com.zhaokx.personalkb.llm.ChatTurn.Role.USER);
        assertThat(last.turns().get(4).content()).contains("问题五");
    }
}
