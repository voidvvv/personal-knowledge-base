package com.zhaokx.personalkb.llm.zhipu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.ZhipuProperties;
import com.zhaokx.personalkb.llm.EmbeddingBatch;
import com.zhaokx.personalkb.llm.LlmException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/** 12.5.1 适配器测试：本地 JDK HttpServer 假服务。 */
class ZhipuEmbeddingAdapterTest {

    private static final String OK_BODY = "{\"model\":\"embedding-3\",\"object\":\"list\",\"data\":"
            + "[{\"index\":0,\"object\":\"embedding\",\"embedding\":[0.1,0.2,0.3,0.4]}],"
            + "\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":0,\"total_tokens\":10}}";

    private static final String ERR_401 = "{\"error\":{\"code\":\"1002\",\"message\":\"invalid\"}}";
    private static final String ERR_429 = "{\"error\":{\"code\":\"1302\",\"message\":\"rate\"}}";
    private static final String ERR_500 = "{\"error\":{\"code\":\"500\",\"message\":\"boom\"}}";
    private static final String ERR_1261 = "{\"error\":{\"code\":\"1261\",\"message\":\"too long\"}}";
    private static final String ERR_1301 = "{\"error\":{\"code\":\"1301\",\"message\":\"sensitive\"}}";
    private static final String ERR_MALFORMED = "{\"unexpected\":true}";

    private HttpServer server;
    private ZhipuEmbeddingAdapter adapter;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private String lastRequestBody;

    @BeforeEach
    void startFakeServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.getInteger("test.http.port", 0)), 0);
        server.start();
        adapter = adapterFor(server.getAddress().getPort());
    }

    @AfterEach
    void stopFakeServer() {
        server.stop(0);
    }

    private ZhipuEmbeddingAdapter adapterFor(int port) {
        ZhipuProperties properties = new ZhipuProperties(
                "http://127.0.0.1:" + port, "test-key", "embedding-3", 4, 5, 2);
        var requestFactory = new JdkClientHttpRequestFactory();
        requestFactory.setReadTimeout(java.time.Duration.ofSeconds(5));
        RestClient restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("Authorization", "Bearer test-key")
                .build();
        return new ZhipuEmbeddingAdapter(restClient, properties, objectMapper, millis -> { });
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Test
    void embed_successReturnsBatch() {
        server.createContext("/embeddings", exchange -> {
            lastRequestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            respond(exchange, 200, OK_BODY);
        });
        EmbeddingBatch batch = adapter.embed(List.of("a", "b"));
        assertThat(batch.model()).isEqualTo("embedding-3");
        assertThat(batch.dimensions()).isEqualTo(4);
        assertThat(batch.vectors()).hasSize(1);
        assertThat(lastRequestBody).contains("embedding-3");
    }

    @Test
    void embed_401FailsWithoutRetry() {
        server.createContext("/embeddings", exchange -> respond(exchange, 401, ERR_401));
        assertThatThrownBy(() -> adapter.embed(List.of("x")))
                .isInstanceOfSatisfying(LlmException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.EMBEDDING_AUTH_ERROR));
    }

    @Test
    void embed_429RetriesUntilSuccess() {
        AtomicInteger attempts = new AtomicInteger();
        server.createContext("/embeddings", exchange -> {
            if (attempts.incrementAndGet() <= 2) {
                respond(exchange, 429, ERR_429);
            } else {
                respond(exchange, 200, OK_BODY);
            }
        });
        EmbeddingBatch batch = adapter.embed(List.of("x"));
        assertThat(batch.vectors()).hasSize(1);
    }

    @Test
    void embed_500ExhaustsRetries() {
        server.createContext("/embeddings", exchange -> respond(exchange, 500, ERR_500));
        assertThatThrownBy(() -> adapter.embed(List.of("x")))
                .isInstanceOfSatisfying(LlmException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.EMBEDDING_FAILED);
                    assertThat(ex.getMessage()).contains("已自动重试 3 次");
                });
    }

    @Test
    void embed_1261NoRetry() {
        server.createContext("/embeddings", exchange -> respond(exchange, 400, ERR_1261));
        assertThatThrownBy(() -> adapter.embed(List.of("x")))
                .isInstanceOfSatisfying(LlmException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.EMBEDDING_INPUT_TOO_LONG));
    }

    @Test
    void embed_1301NoRetry() {
        server.createContext("/embeddings", exchange -> respond(exchange, 400, ERR_1301));
        assertThatThrownBy(() -> adapter.embed(List.of("x")))
                .isInstanceOfSatisfying(LlmException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.EMBEDDING_CONTENT_FILTERED));
    }

    @Test
    void embed_malformedBodyIsTransient() {
        server.createContext("/embeddings", exchange -> respond(exchange, 200, ERR_MALFORMED));
        assertThatThrownBy(() -> adapter.embed(List.of("x")))
                .isInstanceOfSatisfying(LlmException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.EMBEDDING_FAILED));
    }

    @Test
    void embed_emptyInputRejected() {
        assertThatThrownBy(() -> adapter.embed(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
