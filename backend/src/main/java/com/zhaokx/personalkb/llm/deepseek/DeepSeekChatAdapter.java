package com.zhaokx.personalkb.llm.deepseek;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.DeepSeekProperties;
import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatStreamHandle;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatTurn;
import com.zhaokx.personalkb.llm.ChatUsage;
import com.zhaokx.personalkb.llm.LlmException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 2.1/8.3 DeepSeek 对话适配器：POST /chat/completions（stream=true，
 * thinking 关闭，temperature 与 max_tokens 来自 10.2 配置）。
 * JDK HttpClient 拿到响应 InputStream 逐行读取；SseEventParser 解析行；
 * 每个 delta 只取 choices[0].delta.content，用量取最后一个带 usage 的数据块，
 * 结束原因取最后一个非空 finish_reason。
 * 错误分类（8.3）：401/402 → LLM_CONFIG_ERROR（不重试）；429/5xx/连接失败/读取超时 →
 * 收到首个文本增量之前最多自动重试 2 次（退避 0.5s、1s），仍失败分别抛
 * LLM_RATE_LIMITED / LLM_UPSTREAM_ERROR / LLM_TIMEOUT；任何增量之后再出错一律
 * LLM_UPSTREAM_ERROR（流中途断开不重试）。cancel() 关闭响应流停止读取上游；
 * 读取停顿超过 DEEPSEEK_TIMEOUT_SECONDS 由看门狗关闭流（映射 LLM_TIMEOUT）。
 */
public class DeepSeekChatAdapter implements ChatGateway {

    public static final int MAX_RETRIES = 2;
    public static final long[] RETRY_BACKOFF_MILLIS = {500L, 1000L};
    public static final String AUTH_FAILED_MESSAGE = "对话模型服务鉴权失败，请检查 DeepSeek 密钥";
    public static final String RATE_LIMITED_MESSAGE = "对话模型请求过于频繁，请稍后重试";
    public static final String UPSTREAM_ERROR_MESSAGE = "对话模型服务暂时不可用，请稍后重试";
    public static final String TIMEOUT_MESSAGE = "对话模型请求超时，请稍后重试";
    /** F6：退避后已取消 → 停止后续重试（编排按 ABORTED 落库）。 */
    public static final String CANCELLED_MESSAGE = "用户已停止生成";

    private static final Logger log = LoggerFactory.getLogger(DeepSeekChatAdapter.class);
    private static final String CHAT_COMPLETIONS_PATH = "/chat/completions";
    private static final int ERROR_BODY_LIMIT = 2000;
    private static final long WATCHDOG_INTERVAL_MILLIS = 1000L;
    private static final String THINKING_DISABLED = "disabled";
    private static final String DEFAULT_FINISH_REASON = "stop";
    /** 响应头超时：流式请求应在数秒内返回首字节。 */
    static final Duration FIRST_BYTE_TIMEOUT = Duration.ofSeconds(30);

    private final HttpClient httpClient;
    private final DeepSeekProperties properties;
    private final ObjectMapper objectMapper;
    private final Sleeper sleeper;
    private final ScheduledExecutorService watchdogScheduler;

    /** 可注入的休眠，测试里直接计数不真睡。 */
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    public DeepSeekChatAdapter(HttpClient httpClient, DeepSeekProperties properties, ObjectMapper objectMapper,
            Sleeper sleeper, ScheduledExecutorService watchdogScheduler) {
        this.httpClient = httpClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.sleeper = sleeper;
        this.watchdogScheduler = watchdogScheduler;
    }

    @Override
    public void stream(ChatRequest request, ChatStreamListener listener) {
        Map<String, Object> payload = buildPayload(request);
        StreamState state = new StreamState();
        AtomicReference<InputStream> currentStream = new AtomicReference<>();
        AtomicBoolean cancelled = new AtomicBoolean(false);
        ChatStreamHandle handle = () -> {
            cancelled.set(true);
            closeQuietly(currentStream.get());
        };
        listener.onStart(handle);
        ScheduledFuture<?> watchdog = watchdogScheduler.scheduleAtFixedRate(
                () -> {
                    if (state.stallMillis() >= properties.timeoutSeconds() * 1000L) {
                        closeQuietly(currentStream.get());
                    }
                },
                WATCHDOG_INTERVAL_MILLIS, WATCHDOG_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
        try {
            for (int attempt = 0; ; attempt++) {
                try {
                    streamOnce(payload, listener, state, currentStream);
                    return;
                } catch (RetryableUpstreamException ex) {
                    retryOrThrow(ex, state, cancelled, attempt);
                } catch (IOException ex) {
                    LlmException terminal = mapIoFailure(ex, state, cancelled, attempt);
                    if (terminal != null) {
                        throw terminal;
                    }
                    sleepBeforeRetry(attempt);
                    ensureNotCancelled(cancelled);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_ERROR_MESSAGE, ex);
                } catch (LlmException ex) {
                    throw ex;
                }
            }
        } catch (LlmException ex) {
            listener.onError(ex);
        } finally {
            watchdog.cancel(false);
        }
    }

    /** 可重试错误：首个增量之前重试；已收到内容或重试耗尽后按 8.3 映射抛出。 */
    private void retryOrThrow(RetryableUpstreamException ex, StreamState state, AtomicBoolean cancelled, int attempt) {
        if (state.hasReceivedContent()) {
            throw new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_ERROR_MESSAGE, ex);
        }
        if (attempt >= MAX_RETRIES || cancelled.get()) {
            throw ex.toLlmException();
        }
        sleepBeforeRetry(attempt);
        ensureNotCancelled(cancelled);
    }

    /**
     * IO 异常映射：用户取消 → 已取消（编排改判 ABORTED）；停顿超时 → LLM_TIMEOUT；
     * 已收到内容后断开 → LLM_UPSTREAM_ERROR（不重试）；返回 null 表示可重试。
     */
    private LlmException mapIoFailure(IOException ex, StreamState state, AtomicBoolean cancelled, int attempt) {
        if (cancelled.get()) {
            return new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, "用户已停止生成", ex);
        }
        boolean isTimeout = ex instanceof SocketTimeoutException || ex instanceof HttpTimeoutException;
        if (state.hasReceivedContent()) {
            if (state.stallMillis() >= properties.timeoutSeconds() * 1000L) {
                return new LlmException(ErrorCode.LLM_TIMEOUT, TIMEOUT_MESSAGE, ex);
            }
            return new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_ERROR_MESSAGE, ex);
        }
        if (attempt >= MAX_RETRIES) {
            return isTimeout ? new LlmException(ErrorCode.LLM_TIMEOUT, TIMEOUT_MESSAGE, ex)
                    : new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_ERROR_MESSAGE, ex);
        }
        return null;
    }

    private void streamOnce(Map<String, Object> payload, ChatStreamListener listener, StreamState state,
            AtomicReference<InputStream> currentStream) throws IOException, InterruptedException {
        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(properties.baseUrl() + CHAT_COMPLETIONS_PATH))
                .timeout(FIRST_BYTE_TIMEOUT)
                .header("Authorization", "Bearer " + properties.apiKey())
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(objectMapper.writeValueAsBytes(payload)))
                .build();
        HttpResponse<InputStream> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
        currentStream.set(response.body());
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            String body = readBodyLimited(response.body());
            log.debug("对话模型返回 HTTP {}: {}", status, body);
            classifyStatus(status);
            return;
        }
        consumeStream(response.body(), listener, state);
    }

    /** 非 2xx 的错误分类；可重试的抛 RetryableUpstreamException，其余抛 LlmException。 */
    private void classifyStatus(int status) {
        if (status == 429) {
            throw new RetryableUpstreamException(ErrorCode.LLM_RATE_LIMITED, RATE_LIMITED_MESSAGE);
        }
        if (status >= 500) {
            throw new RetryableUpstreamException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_ERROR_MESSAGE);
        }
        if (status == 401 || status == 402) {
            throw new LlmException(ErrorCode.LLM_CONFIG_ERROR, AUTH_FAILED_MESSAGE);
        }
        throw new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_ERROR_MESSAGE);
    }

    private void consumeStream(InputStream stream, ChatStreamListener listener, StreamState state) throws IOException {
        state.touch();
        SseEventParser parser = new SseEventParser();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                state.touch();
                var event = parser.parse(line);
                if (event.isEmpty()) {
                    continue;
                }
                if (event.get().type() == SseEventParser.EventType.DONE) {
                    listener.onComplete(state.toUsage());
                    return;
                }
                handleDataChunk(event.get().data(), listener, state);
            }
        }
        // EOF 但没有收到 [DONE]：上游提前断开。首块之前视为瞬时错误参与首块前重试（F9，
        // 与智谱适配器"网络异常瞬时"口径一致）；已收到内容后断开不重试。
        if (!state.hasReceivedContent()) {
            throw new RetryableUpstreamException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_ERROR_MESSAGE);
        }
        throw new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_ERROR_MESSAGE);
    }

    private void handleDataChunk(String data, ChatStreamListener listener, StreamState state) {
        JsonNode root;
        try {
            root = objectMapper.readTree(data);
        } catch (RuntimeException ex) {
            // F8：上游数据块 JSON 损坏 → LLM_UPSTREAM_ERROR（不作为内部错误逃逸）。
            throw new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_ERROR_MESSAGE, ex);
        }
        JsonNode usageNode = root.path("usage");
        if (usageNode.isObject()) {
            Integer prompt = usageNode.path("prompt_tokens").isNumber() ? usageNode.path("prompt_tokens").asInt() : null;
            Integer completion = usageNode.path("completion_tokens").isNumber() ? usageNode.path("completion_tokens").asInt() : null;
            state.updateUsage(prompt, completion);
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            return;
        }
        JsonNode first = choices.get(0);
        JsonNode finish = first.path("finish_reason");
        if (!finish.isMissingNode() && !finish.isNull() && !finish.asString().isEmpty()) {
            state.updateFinishReason(finish.asString());
        }
        String content = first.path("delta").path("content").asString("");
        if (!content.isEmpty()) {
            state.markContentReceived();
            listener.onDelta(content);
        }
    }

    /** 8.3 调用参数：model、messages、stream、thinking disabled、temperature、max_tokens。 */
    Map<String, Object> buildPayload(ChatRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", properties.chatModel());
        payload.put("messages", buildMessages(request));
        payload.put("stream", true);
        Map<String, String> thinking = new LinkedHashMap<>();
        thinking.put("type", THINKING_DISABLED);
        payload.put("thinking", thinking);
        payload.put("temperature", properties.temperature());
        payload.put("max_tokens",
                request.maxOutputTokens() == null ? properties.maxOutputTokens() : request.maxOutputTokens());
        return payload;
    }

    /** messages = [系统提示] + 历史与当前问题（ChatTurn 顺序）。 */
    private List<Map<String, String>> buildMessages(ChatRequest request) {
        List<Map<String, String>> messages = new ArrayList<>();
        if (request.systemPrompt() != null && !request.systemPrompt().isEmpty()) {
            messages.add(message("system", request.systemPrompt()));
        }
        for (ChatTurn turn : request.turns()) {
            messages.add(message(turn.role() == ChatTurn.Role.USER ? "user" : "assistant", turn.content()));
        }
        return messages;
    }

    private Map<String, String> message(String role, String content) {
        Map<String, String> message = new LinkedHashMap<>();
        message.put("role", role);
        message.put("content", content);
        return message;
    }

    private void sleepBeforeRetry(int attempt) {
        long base = RETRY_BACKOFF_MILLIS[Math.min(attempt, RETRY_BACKOFF_MILLIS.length - 1)];
        try {
            sleeper.sleep(base);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, UPSTREAM_ERROR_MESSAGE, ex);
        }
    }

    /** F6：退避结束、下一次上游调用之前检查取消——客户端已断开就不再发新请求。 */
    private static void ensureNotCancelled(AtomicBoolean cancelled) {
        if (cancelled.get()) {
            throw new LlmException(ErrorCode.LLM_UPSTREAM_ERROR, CANCELLED_MESSAGE);
        }
    }

    private static String readBodyLimited(InputStream stream) {
        if (stream == null) {
            return "";
        }
        try (stream) {
            byte[] bytes = stream.readNBytes(ERROR_BODY_LIMIT);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return "";
        }
    }

    private static void closeQuietly(InputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ex) {
                // 关闭失败无需处理：取消路径的尽力而为操作
            }
        }
    }

    /** 单次流式调用的状态：用量、结束原因、是否已收到内容、最近一次收到数据的时间。 */
    private static final class StreamState {
        private final AtomicLong lastActivityMillis = new AtomicLong(System.currentTimeMillis());
        private volatile Integer promptTokens;
        private volatile Integer completionTokens;
        private volatile String finishReason;
        private volatile boolean contentReceived;

        void touch() {
            lastActivityMillis.set(System.currentTimeMillis());
        }

        long stallMillis() {
            return System.currentTimeMillis() - lastActivityMillis.get();
        }

        void markContentReceived() {
            contentReceived = true;
        }

        boolean hasReceivedContent() {
            return contentReceived;
        }

        synchronized void updateUsage(Integer prompt, Integer completion) {
            if (prompt != null) {
                this.promptTokens = prompt;
            }
            if (completion != null) {
                this.completionTokens = completion;
            }
        }

        synchronized void updateFinishReason(String reason) {
            this.finishReason = reason;
        }

        ChatUsage toUsage() {
            return new ChatUsage(promptTokens, completionTokens,
                    finishReason == null ? DEFAULT_FINISH_REASON : finishReason);
        }
    }

    /** 可重试的上游错误：携带耗尽重试后要抛出的 LlmException 形状。 */
    private static final class RetryableUpstreamException extends RuntimeException {
        private final ErrorCode errorCode;
        private final String message;

        RetryableUpstreamException(ErrorCode errorCode, String message) {
            this.errorCode = errorCode;
            this.message = message;
        }

        LlmException toLlmException() {
            return new LlmException(errorCode, message);
        }
    }
}
