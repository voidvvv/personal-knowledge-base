package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.memo.support.OrganizeTestChatGateway;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * FR-L3：总开关关闭（mock profile 默认关闭）时保存备忘不调用模型、状态保持 NONE。
 * 生产默认仍然是 true（application.yml），这里只验证测试/关闭档位。
 */
@Import(MemoOrganizeDisabledIntegrationTest.OrganizeGatewayConfig.class)
class MemoOrganizeDisabledIntegrationTest extends AbstractIntegrationTest {

    private static final String BASE = "/api/v1/memos";
    private static final AtomicInteger IP_COUNTER = new AtomicInteger(6000);

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private OrganizeTestChatGateway gateway;

    @TestConfiguration(proxyBeanMethods = false)
    static class OrganizeGatewayConfig {
        @Bean
        @Primary
        OrganizeTestChatGateway organizeTestChatGateway() {
            return new OrganizeTestChatGateway();
        }
    }

    @BeforeEach
    void resetGateway() {
        gateway.reset();
    }

    @Test
    void disabledSwitchDoesNotCallModelAndLeavesStatusNone() throws Exception {
        String memoId = createMemo("关闭整理建议后保存的备忘");
        awaitReady(memoId);
        // 给可能的异步整理留一点时间，再确认一次模型调用都没有
        Thread.sleep(500);
        assertThat(gateway.calls.get()).isZero();
        assertThat(organizeStatusOf(memoId)).isEqualTo("NONE");
        assertThat(suggestionCountOf(memoId)).isZero();
    }

    private String createMemo(String content) throws Exception {
        MvcResult result = mockMvc.perform(post(BASE).with(nextIp())
                        .contentType("application/json")
                        .content("{\"content\":\"" + content + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return com.jayway.jsonpath.JsonPath.read(body, "$.data.id").toString();
    }

    private RequestPostProcessor nextIp() {
        String ip = "10.61." + IP_COUNTER.getAndIncrement() + ".9";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private void awaitReady(String memoId) throws Exception {
        Instant deadline = Instant.now().plusSeconds(15);
        while (!"READY".equals(documentStatusOf(memoId))) {
            if (Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("memo not READY within 15s: " + documentStatusOf(memoId));
            }
            Thread.sleep(100);
        }
    }

    private String documentStatusOf(String memoId) {
        return jdbcClient.sql("SELECT status FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(memoId))
                .query(String.class).optional().orElse("MISSING");
    }

    private String organizeStatusOf(String memoId) {
        return jdbcClient.sql("SELECT organize_status FROM kb_memo WHERE document_id = :id")
                .param("id", UUID.fromString(memoId))
                .query(String.class).optional().orElse("MISSING");
    }

    private long suggestionCountOf(String memoId) {
        Long count = jdbcClient.sql("""
                SELECT jsonb_array_length(organize_suggestions) FROM kb_memo WHERE document_id = :id
                """)
                .param("id", UUID.fromString(memoId))
                .query(Long.class).single();
        return count == null ? 0 : count;
    }
}
