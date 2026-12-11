package com.zhaokx.personalkb.llm.zhipu;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.MemoVisionProperties;
import com.zhaokx.personalkb.llm.LlmException;
import com.zhaokx.personalkb.llm.VisionGateway;
import com.zhaokx.personalkb.memo.application.MemoVisionPrompt;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 17.9.4 / D35 智谱视觉模型适配器：POST /chat/completions，Bearer 鉴权，
 * chat 系视觉模型按里程碑一实测传裸 base64（不是 data URL；glm-ocr 的 layout_parsing
 * 形态不选）。一张图一次请求，不把多张图塞进同一次调用。
 *
 * <p>失败分类：401 → LLM_CONFIG_ERROR（鉴权）；408/429 → LLM_TIMEOUT/LLM_RATE_LIMITED；
 * 5xx 与网络异常 → LLM_UPSTREAM_ERROR；其他 4xx → LLM_UPSTREAM_ERROR。
 * 单次调用的超时由装配时的 RestClient 读超时与上层 Future 看门狗共同限制；
 * 失败重试一次由 MemoImageRecognitionService 负责，不在适配器里无限重试。
 * 日志与异常信息不含图片字节、base64 与密钥。
 */
public class ZhipuVisionAdapter implements VisionGateway {

    public static final String AUTH_FAILED_MESSAGE = "视觉模型鉴权失败，请检查智谱密钥";
    public static final String UPSTREAM_FAILED_MESSAGE = "视觉模型暂时不可用，请稍后重试";
    public static final String EMPTY_RESULT_MESSAGE = "视觉模型没有返回文字";

    private static final String CHAT_COMPLETIONS_PATH = "/chat/completions";
    private static final int MAX_UPSTREAM_MESSAGE = 200;

    private final RestClient restClient;
    private final MemoVisionProperties properties;
    private final ObjectMapper objectMapper;

    public ZhipuVisionAdapter(RestClient restClient, MemoVisionProperties properties,
            ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String describeImage(byte[] image, String mimeType) {
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("model", properties.model());
        requestBody.put("messages", List.of(Map.of(
                "role", "user",
                "content", List.of(
                        Map.of("type", "image_url", "image_url",
                                Map.of("url", Base64.getEncoder().encodeToString(image))),
                        Map.of("type", "text", "text", MemoVisionPrompt.PROMPT)))));
        requestBody.put("temperature", 0.1);
        String responseBody;
        try {
            responseBody = restClient.post()
                    .uri(CHAT_COMPLETIONS_PATH)
                    .body(requestBody)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException ex) {
            throw classifyStatus(ex.getStatusCode());
        } catch (LlmException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // 连接失败、读超时等网络异常按上游暂时不可用处理，由上层决定重试一次。
            throw new LlmException(ErrorCode.LLM_UPSTREAM_ERROR,
                    UPSTREAM_FAILED_MESSAGE + "（" + ex.getClass().getSimpleName() + "）", ex);
        }
        return parseContent(responseBody);
    }

    private RuntimeException classifyStatus(HttpStatusCode status) {
        if (status.value() == 401 || status.value() == 403) {
            return new LlmException(ErrorCode.LLM_CONFIG_ERROR, AUTH_FAILED_MESSAGE);
        }
        if (status.value() == 408) {
            return new LlmException(ErrorCode.LLM_TIMEOUT, "视觉模型调用超时");
        }
        if (status.value() == 429) {
            return new LlmException(ErrorCode.LLM_RATE_LIMITED, "视觉模型限流，请稍后重试");
        }
        return new LlmException(ErrorCode.LLM_UPSTREAM_ERROR,
                UPSTREAM_FAILED_MESSAGE + "（HTTP " + status.value() + "）");
    }

    private String parseContent(String responseBody) {
        JsonNode root = objectMapper.readTree(responseBody == null ? "" : responseBody);
        JsonNode error = root.path("error");
        if (!error.isMissingNode()) {
            throw new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_FAILED_MESSAGE);
        }
        JsonNode content = root.path("choices").path(0).path("message").path("content");
        String text = content.asString("").strip();
        if (text.isEmpty()) {
            throw new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, EMPTY_RESULT_MESSAGE);
        }
        return text;
    }

    /** 仅用于日志：不落上游原始响应，也不含图片或密钥。 */
    public static String describe(Throwable error) {
        if (error == null) {
            return "unknown";
        }
        String message = error.getMessage();
        if (message == null) {
            return error.getClass().getSimpleName();
        }
        return message.length() <= MAX_UPSTREAM_MESSAGE
                ? message : message.substring(0, MAX_UPSTREAM_MESSAGE);
    }
}
