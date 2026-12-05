package com.zhaokx.personalkb.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.application.IngestionWorker;
import com.zhaokx.personalkb.document.support.SampleFiles;
import com.zhaokx.personalkb.llm.EmbeddingBatch;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import com.zhaokx.personalkb.llm.LlmException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 13.4 验收 4：向量化模拟为 429 与 500 → 瞬时错误；文档先自动重试，
 * 达到 3 次后停在 FAILED（错误信息含"已自动重试 3 次"）；手动重试后恢复。
 */
class EmbeddingFailureIntegrationTest extends AbstractIntegrationTest {

    static final AtomicReference<String> GATEWAY_MODE = new AtomicReference<>("OK");

    @TestConfiguration
    static class FailingGatewayConfig {
        @Bean
        @Primary
        EmbeddingGateway flakyEmbeddingGateway() {
            return inputs -> {
                if ("TRANSIENT".equals(GATEWAY_MODE.get())) {
                    throw new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, "模拟 429/500");
                }
                List<double[]> vectors = new java.util.ArrayList<>();
                for (int i = 0; i < inputs.size(); i++) {
                    double[] v = new double[1024];
                    v[0] = 0.5;
                    vectors.add(v);
                }
                return new EmbeddingBatch(vectors, "stub-embedding", 1024);
            };
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @org.springframework.beans.factory.annotation.Autowired
    private IngestionWorker worker;

    @Test
    void transientEmbeddingFailure_retriesThreeTimesThenManualRetrySucceeds() throws Exception {
        GATEWAY_MODE.set("TRANSIENT");
        try {
            String categoryId = createCategory();
            String documentId = upload(categoryId);
            assertThat(awaitStatus(documentId, "FAILED")).isEqualTo("FAILED");
            JsonNode failed = perform(get("/api/v1/documents/" + documentId), 200).path("data");
            assertThat(failed.path("errorCode").asString()).isEqualTo("EMBEDDING_FAILED");
            assertThat(failed.path("errorMessage").asString()).contains("已自动重试 3 次");
            worker.inspect();
            assertThat(awaitStatus(documentId, "FAILED")).isEqualTo("FAILED");
            worker.inspect();
            assertThat(awaitStatus(documentId, "FAILED")).isEqualTo("FAILED");
            JsonNode stuck = perform(get("/api/v1/documents/" + documentId), 200).path("data");
            assertThat(stuck.path("processingAttempts").asInt()).isEqualTo(3);
            assertThat(stuck.path("status").asString()).isEqualTo("FAILED");
            GATEWAY_MODE.set("OK");
            perform(post("/api/v1/documents/" + documentId + "/retry"), 202);
            assertThat(awaitStatus(documentId, "READY")).isEqualTo("READY");
        } finally {
            GATEWAY_MODE.set("OK");
        }
    }

    private String createCategory() throws Exception {
        String body = "{\"name\":\"瞬时失败知识库\"}";
        var result = mockMvc.perform(post("/api/v1/categories")
                        .contentType("application/json").content(body)
                        .with(request -> {
                            request.setRemoteAddr("10.11.1.9");
                            return request;
                        }))
                .andExpect(status().isCreated())
                .andReturn();
        return json(result).path("data").path("id").asString();
    }


    private String upload(String categoryId) throws Exception {
        var filePart = new org.springframework.mock.web.MockMultipartFile(
                "file", "瞬时失败.txt", "application/octet-stream", SampleFiles.txt());
        var builder = multipart("/api/v1/documents").file(filePart).param("categoryId", categoryId)
                .with(request -> {
                            request.setRemoteAddr("10.11.2.9");
                            return request;
                        });
        var result = mockMvc.perform(builder).andExpect(status().isAccepted()).andReturn();
        return json(result).path("data").path("results").get(0).path("documentId").asString();
    }

    private JsonNode json(org.springframework.test.web.servlet.MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String awaitStatus(String documentId, String... statuses) throws Exception {
        long deadline = System.currentTimeMillis() + 60000;
        String last = "";
        while (System.currentTimeMillis() < deadline) {
            var result = mockMvc.perform(get("/api/v1/documents/" + documentId)
                            .with(request -> {
                            request.setRemoteAddr("10.11.3.9");
                            return request;
                        }))
                    .andExpect(status().isOk()).andReturn();
            last = json(result).path("data").path("status").asString();
            for (String s : statuses) {
                if (s.equals(last)) {
                    return last;
                }
            }
            Thread.sleep(150);
        }
        throw new AssertionError("等待状态超时: " + last);
    }

    private JsonNode perform(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
            int expectedStatus) throws Exception {
        var result = mockMvc.perform(builder
                        .with(request -> {
                            request.setRemoteAddr("10.11.4.9");
                            return request;
                        }))
                .andExpect(status().is(expectedStatus)).andReturn();
        return json(result);
    }
}
