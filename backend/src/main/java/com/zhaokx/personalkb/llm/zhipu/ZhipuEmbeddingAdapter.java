package com.zhaokx.personalkb.llm.zhipu;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.ZhipuProperties;
import com.zhaokx.personalkb.llm.EmbeddingBatch;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import com.zhaokx.personalkb.llm.LlmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 2.2/8.1 智谱 embedding-3 适配器：POST /embeddings，Bearer 鉴权，
 * 请求体 {model, input: [..], dimensions}。错误按"HTTP 状态码 + 业务码"分类：
 * 401 → EMBEDDING_AUTH_ERROR；1261 → EMBEDDING_INPUT_TOO_LONG；1301 →
 * EMBEDDING_CONTENT_FILTERED（都不重试）；408/429/5xx/网络异常为瞬时错误，
 * 单次调用内指数退避重试 3 次（0.5s、1s、2s + 随机抖动），仍失败抛
 * EMBEDDING_FAILED。其他 4xx → EMBEDDING_UPSTREAM_ERROR。
 */
public class ZhipuEmbeddingAdapter implements EmbeddingGateway {

    public static final long[] BACKOFF_MILLIS = {500L, 1000L, 2000L};
    public static final int MAX_RETRIES = BACKOFF_MILLIS.length;
    public static final String AUTH_FAILED_MESSAGE = "向量化服务鉴权失败，请检查智谱密钥";
    public static final String INPUT_TOO_LONG_MESSAGE = "切片超过向量化服务的长度限制";
    public static final String CONTENT_FILTERED_MESSAGE = "内容触发了向量化服务的内容安全策略";
    public static final String UPSTREAM_RETRIED_MESSAGE = "向量化服务暂时不可用，已自动重试 " + MAX_RETRIES + " 次";
    public static final String RESPONSE_INVALID_MESSAGE = "向量化服务返回数据异常";

    private static final Logger log = LoggerFactory.getLogger(ZhipuEmbeddingAdapter.class);
    private static final String EMBEDDINGS_PATH = "/embeddings";
    private static final int JITTER_FRACTION = 5;

    private final RestClient restClient;
    private final ZhipuProperties properties;
    private final ObjectMapper objectMapper;
    private final Sleeper sleeper;

    public ZhipuEmbeddingAdapter(RestClient restClient, ZhipuProperties properties, ObjectMapper objectMapper,
            Sleeper sleeper) {
        this.restClient = restClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.sleeper = sleeper;
    }

    @Override
    public EmbeddingBatch embed(List<String> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            throw new IllegalArgumentException("inputs 不能为空");
        }
        TransientUpstreamException lastTransient = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                return embedOnce(inputs);
            } catch (TransientUpstreamException ex) {
                lastTransient = ex;
                if (attempt < MAX_RETRIES) {
                    sleepWithBackoff(attempt);
                }
            }
        }
        log.warn("向量化瞬时错误，重试 {} 次后仍失败: {}", MAX_RETRIES, lastTransient.getMessage());
        throw new LlmException(ErrorCode.EMBEDDING_FAILED, UPSTREAM_RETRIED_MESSAGE, lastTransient);
    }

    private EmbeddingBatch embedOnce(List<String> inputs) {
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("model", properties.embeddingModel());
        requestBody.put("input", inputs);
        requestBody.put("dimensions", properties.embeddingDimensions());
        String responseBody;
        try {
            responseBody = restClient.post()
                    .uri(EMBEDDINGS_PATH)
                    .body(requestBody)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException ex) {
            throw classifyStatus(ex.getStatusCode(), ex.getResponseBodyAsString());
        } catch (LlmException ex) {
            throw ex;
        } catch (Exception ex) {
            // 连接失败、超时等网络异常都是瞬时错误
            throw new TransientUpstreamException("网络异常: " + ex.getClass().getSimpleName(), ex);
        }
        JsonNode root = objectMapper.readTree(responseBody == null ? "" : responseBody);
        JsonNode error = root.path("error");
        if (!error.isMissingNode()) {
            throw classifyBusinessError(error);
        }
        return parseSuccess(root);
    }

    /** 4xx/5xx：按 2.2 的"HTTP 状态码 + 业务码"分类。 */
    private RuntimeException classifyStatus(HttpStatusCode status, String body) {
        if (status.value() == 401) {
            return new LlmException(ErrorCode.EMBEDDING_AUTH_ERROR, AUTH_FAILED_MESSAGE);
        }
        String businessCode = businessCodeOf(body);
        if ("1261".equals(businessCode)) {
            return new LlmException(ErrorCode.EMBEDDING_INPUT_TOO_LONG, INPUT_TOO_LONG_MESSAGE);
        }
        if ("1301".equals(businessCode)) {
            return new LlmException(ErrorCode.EMBEDDING_CONTENT_FILTERED, CONTENT_FILTERED_MESSAGE);
        }
        if (status.value() == 408 || status.value() == 429 || status.is5xxServerError()) {
            return new TransientUpstreamException("HTTP " + status.value());
        }
        return new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, RESPONSE_INVALID_MESSAGE);
    }

    private LlmException classifyBusinessError(JsonNode error) {
        String businessCode = error.path("code").asString(null);
        String upstreamMessage = error.path("message").asString("向量化服务返回错误");
        if ("1261".equals(businessCode)) {
            return new LlmException(ErrorCode.EMBEDDING_INPUT_TOO_LONG, INPUT_TOO_LONG_MESSAGE);
        }
        if ("1301".equals(businessCode)) {
            return new LlmException(ErrorCode.EMBEDDING_CONTENT_FILTERED, CONTENT_FILTERED_MESSAGE);
        }
        if ("1000".equals(businessCode) || "1001".equals(businessCode) || "1003".equals(businessCode)) {
            return new LlmException(ErrorCode.EMBEDDING_AUTH_ERROR, AUTH_FAILED_MESSAGE);
        }
        if ("1113".equals(businessCode) || "1302".equals(businessCode) || "1305".equals(businessCode)) {
            throw new TransientUpstreamException("业务码 " + businessCode);
        }
        log.warn("智谱返回未预期的业务码 {}: {}", businessCode, upstreamMessage);
        return new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, RESPONSE_INVALID_MESSAGE);
    }

    private String businessCodeOf(String body) {
        JsonNode root = objectMapper.readTree(body == null ? "" : body);
        return root.path("error").path("code").asString(null);
    }

    private EmbeddingBatch parseSuccess(JsonNode root) {
        String model = root.path("model").asString(properties.embeddingModel());
        JsonNode data = root.path("data");
        if (!data.isArray() || data.isEmpty()) {
            throw new TransientUpstreamException("响应缺少 data 数组");
        }
        List<double[]> vectors = new ArrayList<>();
        for (JsonNode item : data) {
            JsonNode embedding = item.path("embedding");
            if (!embedding.isArray()) {
                throw new TransientUpstreamException("响应缺少 embedding 数组");
            }
            double[] vector = new double[embedding.size()];
            for (int i = 0; i < vector.length; i++) {
                vector[i] = embedding.get(i).asDouble();
            }
            vectors.add(vector);
        }
        return new EmbeddingBatch(vectors, model, vectors.getFirst().length);
    }

    private void sleepWithBackoff(int attempt) {
        long base = BACKOFF_MILLIS[Math.min(attempt, BACKOFF_MILLIS.length - 1)];
        long jitter = ThreadLocalRandom.current().nextLong(Math.max(1, base / JITTER_FRACTION));
        try {
            sleeper.sleep(base + jitter);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LlmException(ErrorCode.EMBEDDING_FAILED, UPSTREAM_RETRIED_MESSAGE, ex);
        }
    }

    /** 瞬时错误内部标记：走退避重试，耗尽后转 EMBEDDING_FAILED。 */
    private static final class TransientUpstreamException extends RuntimeException {
        private TransientUpstreamException(String message) {
            super(message);
        }

        private TransientUpstreamException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 可注入的休眠，测试里直接计数不真睡。 */
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }
}
