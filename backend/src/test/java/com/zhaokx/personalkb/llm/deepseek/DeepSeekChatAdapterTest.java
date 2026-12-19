package com.zhaokx.personalkb.llm.deepseek;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.DeepSeekProperties;
import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatStreamHandle;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatTurn;
import com.zhaokx.personalkb.llm.ChatUsage;
import com.zhaokx.personalkb.llm.LlmException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 13.6 验收 7 与 8.3 错误处理：请求体关闭思考；401/429/500/超时分类；
 * 首个增量之前自动重试 2 次；中途断开不重试；cancel 停止读取上游。
 */
class DeepSeekChatAdapterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DeepSeekProperties PROPS = new DeepSeekProperties(
            "https://api.deepseek.com", "test-key", "deepseek-flash", 120, 2048, 0.3);

    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "watchdog-test");
        t.setDaemon(true);
        return t;
    });

    @AfterEach
    void tearDown() {
        watchdog.shutdownNow();
    }

    private DeepSeekChatAdapter adapter(HttpClient client) {
        return new DeepSeekChatAdapter(client, PROPS, JSON, millis -> { }, watchdog);
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<InputStream> response(int status, InputStream body) {
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        return response;
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<InputStream> response(int status, String body) {
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        return response;
    }

    @SuppressWarnings("unchecked")
    private static HttpClient clientReturning(HttpResponse<InputStream>... responses)
            throws IOException, InterruptedException {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream>[] rest = java.util.Arrays.copyOfRange(responses, 1, responses.length);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(responses[0], rest);
        return client;
    }

    private static HttpClient clientThrowing(IOException failure) throws IOException, InterruptedException {
        HttpClient client = mock(HttpClient.class);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenThrow(failure);
        return client;
    }

    /** 收集回调的 listener（顺序记录 deltas，单次终态）。 */
    private static final class RecordingListener implements ChatStreamListener {
        final List<String> deltas = new ArrayList<>();
        ChatUsage completedUsage;
        LlmException error;
        ChatStreamHandle handle;

        @Override
        public void onStart(ChatStreamHandle handle) {
            this.handle = handle;
        }

        @Override
        public void onDelta(String delta) {
            deltas.add(delta);
        }

        @Override
        public void onComplete(ChatUsage usage) {
            completedUsage = usage;
        }

        @Override
        public void onError(LlmException error) {
            this.error = error;
        }
    }

    private static final class CountingSleeper implements DeepSeekChatAdapter.Sleeper {
        final List<Long> sleeps = new ArrayList<>();

        @Override
        public void sleep(long millis) {
            sleeps.add(millis);
        }
    }

    @Test
    void requestBody_disablesThinking_accordingTo83() throws Exception {
        HttpClient client = clientReturning(response(200, sseBody("答案", "stop", 12, 34)));
        DeepSeekChatAdapter adapter = adapter(client);
        var payload = adapter.buildPayload(new ChatRequest("系统提示", List.of(
                new ChatTurn(ChatTurn.Role.USER, "问题"),
                new ChatTurn(ChatTurn.Role.ASSISTANT, "历史回答"))));
        String json = JSON.writeValueAsString(payload);
        assertThat(json).contains("\"thinking\":{\"type\":\"disabled\"}");
        assertThat(json).contains("\"stream\":true");
        assertThat(json).contains("\"model\":\"deepseek-flash\"");
        assertThat(json).contains("\"temperature\":0.3");
        assertThat(json).contains("\"max_tokens\":2048");
        assertThat(json).contains("\"role\":\"system\"");
        assertThat(json).contains("\"role\":\"user\"");
        assertThat(json).contains("\"role\":\"assistant\"");
    }

    @Test
    void requestBody_overrideIsScopedToOneRequest() {
        var adapter = adapter(mock(HttpClient.class));
        var normal = request();
        var wiki = new ChatRequest(normal.systemPrompt(), normal.turns(), 8192);
        assertThat(adapter.buildPayload(wiki)).containsEntry("max_tokens", 8192);
        assertThat(adapter.buildPayload(normal)).containsEntry("max_tokens", 2048);
    }

    @Test
    void stream_preservesLengthStopAcrossFinalUsageChunk() throws Exception {
        var client = clientReturning(response(200, """
                data: {"choices":[{"delta":{"content":"{"}}]}

                data: {"choices":[{"delta":{},"finish_reason":"length"}]}

                data: {"choices":[],"usage":{"prompt_tokens":42,"completion_tokens":2048}}

                data: [DONE]

                """));
        var listener = new RecordingListener();
        adapter(client).stream(request(), listener);
        assertThat(listener.completedUsage).isEqualTo(new ChatUsage(42, 2048, "length"));
        assertThat(listener.error).isNull();
    }

    @Test
    void stream_forwardsDeltas_usage_andFinishReason() throws Exception {
        HttpClient client = clientReturning(response(200, sseBody("答案", "stop", 12, 34)));
        RecordingListener listener = new RecordingListener();
        adapter(client).stream(request(), listener);
        assertThat(listener.deltas).containsExactly("答案");
        assertThat(listener.completedUsage).isNotNull();
        assertThat(listener.completedUsage.promptTokens()).isEqualTo(12);
        assertThat(listener.completedUsage.completionTokens()).isEqualTo(34);
        assertThat(listener.completedUsage.finishReason()).isEqualTo("stop");
        assertThat(listener.error).isNull();
    }

    @Test
    void unauthorized_onFirstCall_mapsConfigError_withoutRetry() throws Exception {
        HttpClient client = clientReturning(response(401, "{\"error\":\"bad key\"}"));
        CountingSleeper sleeper = new CountingSleeper();
        RecordingListener listener = new RecordingListener();
        new DeepSeekChatAdapter(client, PROPS, JSON, sleeper, watchdog).stream(request(), listener);
        assertThat(listener.error).isNotNull();
        assertThat(listener.error.getErrorCode()).isEqualTo(ErrorCode.LLM_CONFIG_ERROR);
        assertThat(sleeper.sleeps).isEmpty();
    }

    @Test
    void rateLimited_retriesTwiceBeforeFirstDelta_thenSucceeds() throws Exception {
        HttpClient client = clientReturning(
                response(429, "rate"),
                response(429, "rate"),
                response(200, sseBody("恢复", "stop", 1, 2)));
        CountingSleeper sleeper = new CountingSleeper();
        RecordingListener listener = new RecordingListener();
        new DeepSeekChatAdapter(client, PROPS, JSON, sleeper, watchdog).stream(request(), listener);
        assertThat(listener.deltas).containsExactly("恢复");
        assertThat(sleeper.sleeps).containsExactly(500L, 1000L);
    }

    @Test
    void rateLimited_exhausted_mapsRateLimited() throws Exception {
        HttpClient client = clientReturning(
                response(429, "rate"), response(429, "rate"), response(429, "rate"));
        CountingSleeper sleeper = new CountingSleeper();
        RecordingListener listener = new RecordingListener();
        new DeepSeekChatAdapter(client, PROPS, JSON, sleeper, watchdog).stream(request(), listener);
        assertThat(listener.error).isNotNull();
        assertThat(listener.error.getErrorCode()).isEqualTo(ErrorCode.LLM_RATE_LIMITED);
        assertThat(sleeper.sleeps).hasSize(2);
    }

    @Test
    void serverError_retries_thenMapsUpstreamError() throws Exception {
        HttpClient client = clientReturning(
                response(500, "boom"), response(500, "boom"), response(500, "boom"));
        CountingSleeper sleeper = new CountingSleeper();
        RecordingListener listener = new RecordingListener();
        new DeepSeekChatAdapter(client, PROPS, JSON, sleeper, watchdog).stream(request(), listener);
        assertThat(listener.error.getErrorCode()).isEqualTo(ErrorCode.LLM_UPSTREAM_ERROR);
    }

    @Test
    void timeout_mapsTimeoutError() throws Exception {
        HttpClient client = clientThrowing(new java.net.http.HttpTimeoutException("请求超时"));
        RecordingListener listener = new RecordingListener();
        new DeepSeekChatAdapter(client, PROPS, JSON, new CountingSleeper(), watchdog).stream(request(), listener);
        assertThat(listener.error.getErrorCode()).isEqualTo(ErrorCode.LLM_TIMEOUT);
    }

    @Test
    void connectFailure_retries_thenMapsUpstreamError() throws Exception {
        HttpClient client = clientThrowing(new IOException("连接失败"));
        RecordingListener listener = new RecordingListener();
        new DeepSeekChatAdapter(client, PROPS, JSON, new CountingSleeper(), watchdog).stream(request(), listener);
        assertThat(listener.error.getErrorCode()).isEqualTo(ErrorCode.LLM_UPSTREAM_ERROR);
    }

    /** 模拟一直有数据但在 close 后抛 IOException 的流（取消路径）。 */
    private static final class CancelableSlowStream extends java.io.InputStream {
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile boolean closed;

        @Override
        public int read() throws IOException {
            if (closed) {
                throw new IOException("Stream closed");
            }
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            if (closed) {
                throw new IOException("Stream closed");
            }
            return -1;
        }

        @Override
        public void close() {
            closed = true;
            release.countDown();
        }
    }

    @Test
    void cancel_stopsReadingUpstream_andReportsCancelled() throws Exception {
        HttpClient client = clientReturning(response(200, new CancelableSlowStream()));
        RecordingListener listener = new RecordingListener();
        adapter(client).stream(request(), listener);
        assertThat(listener.handle).isNotNull();
        listener.handle.cancel();
        assertThat(listener.error).isNotNull();
        assertThat(listener.error.getErrorCode()).isEqualTo(ErrorCode.LLM_UPSTREAM_ERROR);
    }

    private static ChatRequest request() {
        return new ChatRequest("系统提示", List.of(new ChatTurn(ChatTurn.Role.USER, "问题")));
    }

    /** F8：上游数据块 JSON 损坏 → LLM_UPSTREAM_ERROR，不作为内部错误逃逸。 */
    @Test
    void corruptJsonChunk_mapsUpstreamError_notInternalError() throws Exception {
        HttpClient client = clientReturning(response(200, new ByteArrayInputStream(
                "data: {broken json\n\n".getBytes(StandardCharsets.UTF_8))));
        RecordingListener listener = new RecordingListener();
        new DeepSeekChatAdapter(client, PROPS, JSON, new CountingSleeper(), watchdog).stream(request(), listener);
        assertThat(listener.error).isNotNull();
        assertThat(listener.error.getErrorCode()).isEqualTo(ErrorCode.LLM_UPSTREAM_ERROR);
    }

    /** F9：上游在首块之前提前 EOF → 参与首块前重试，重试耗尽映射 LLM_UPSTREAM_ERROR。 */
    @Test
    void eofBeforeFirstChunk_retries_thenMapsUpstreamError() throws Exception {
        HttpClient client = clientReturning(
                response(200, new ByteArrayInputStream(new byte[0])),
                response(200, new ByteArrayInputStream(new byte[0])),
                response(200, new ByteArrayInputStream(new byte[0])));
        CountingSleeper sleeper = new CountingSleeper();
        RecordingListener listener = new RecordingListener();
        new DeepSeekChatAdapter(client, PROPS, JSON, sleeper, watchdog).stream(request(), listener);
        assertThat(listener.error.getErrorCode()).isEqualTo(ErrorCode.LLM_UPSTREAM_ERROR);
        assertThat(sleeper.sleeps).hasSize(2);
    }

    /** F9 对照：EOF 前已收到内容 → 不重试，直接 LLM_UPSTREAM_ERROR。 */
    @Test
    void eofAfterContent_doesNotRetry() throws Exception {
        HttpClient client = clientReturning(response(200, new ByteArrayInputStream(
                "data: {\"choices\":[{\"delta\":{\"content\":\"前半\"}}]}\n\n".getBytes(StandardCharsets.UTF_8))));
        CountingSleeper sleeper = new CountingSleeper();
        RecordingListener listener = new RecordingListener();
        new DeepSeekChatAdapter(client, PROPS, JSON, sleeper, watchdog).stream(request(), listener);
        assertThat(listener.error.getErrorCode()).isEqualTo(ErrorCode.LLM_UPSTREAM_ERROR);
        assertThat(sleeper.sleeps).isEmpty();
    }

    /** F6：退避期间用户取消 → 退避结束不再发起下一次上游调用（无修复时退避次数会是 2）。 */
    @Test
    void cancelDuringBackoff_stopsBeforeNextUpstreamCall() throws Exception {
        RecordingListener listener = new RecordingListener();
        List<Long> sleeps = new ArrayList<>();
        DeepSeekChatAdapter.Sleeper cancelDuringBackoff = millis -> {
            sleeps.add(millis);
            listener.handle.cancel();
        };
        HttpClient client = clientThrowing(new IOException("连接失败"));
        new DeepSeekChatAdapter(client, PROPS, JSON, cancelDuringBackoff, watchdog).stream(request(), listener);
        assertThat(listener.error).isNotNull();
        assertThat(listener.error.getErrorCode()).isEqualTo(ErrorCode.LLM_UPSTREAM_ERROR);
        assertThat(sleeps).hasSize(1);
    }

    private static String sseBody(String content, String finishReason, int promptTokens, int completionTokens) {
        StringBuilder sb = new StringBuilder();
        sb.append(": 注释行应被忽略\n\n");
        sb.append("data: {\"choices\":[{\"delta\":{\"content\":\"").append(content).append("\"}}]}\n\n");
        sb.append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"").append(finishReason)
                .append("\"}],\"usage\":{\"prompt_tokens\":").append(promptTokens)
                .append(",\"completion_tokens\":").append(completionTokens).append("}}\n\n");
        sb.append("data: [DONE]\n\n");
        return sb.toString();
    }
}
