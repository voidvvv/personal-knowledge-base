package com.zhaokx.personalkb.chat.api;

import com.zhaokx.personalkb.chat.application.ChatMessageQueryService;
import com.zhaokx.personalkb.chat.application.CollectingChatSink;
import com.zhaokx.personalkb.chat.application.ChatOrchestrationService;
import com.zhaokx.personalkb.chat.application.ChatSessionService;
import com.zhaokx.personalkb.chat.application.SseChatSink;
import com.zhaokx.personalkb.chat.domain.ChatSession;
import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.PageResponse;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

/**
 * 7.7 会话端点。流式：SseEmitter + 虚拟线程执行编排；非流式（?stream=false）
 * 阻塞收集后返回完整消息。流开始之前的错误（校验、会话不存在）走普通 HTTP 错误。
 */
@RestController
@RequestMapping("/api/v1/chat/sessions")
public class ChatController {

    public static final int MIN_PAGE = 1;
    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 100;
    public static final int DEFAULT_PAGE = 1;
    public static final int DEFAULT_LIMIT = 20;

    private final ChatSessionService sessionService;
    private final ChatOrchestrationService orchestration;
    private final ChatMessageQueryService messageQueryService;
    private final ExecutorService chatStreamExecutor;
    private final ObjectMapper objectMapper;
    private final java.util.concurrent.ScheduledExecutorService pingScheduler;

    public ChatController(ChatSessionService sessionService, ChatOrchestrationService orchestration,
            ChatMessageQueryService messageQueryService, ExecutorService chatStreamExecutor,
            ObjectMapper objectMapper, java.util.concurrent.ScheduledExecutorService chatPingScheduler) {
        this.sessionService = sessionService;
        this.orchestration = orchestration;
        this.messageQueryService = messageQueryService;
        this.chatStreamExecutor = chatStreamExecutor;
        this.objectMapper = objectMapper;
        this.pingScheduler = chatPingScheduler;
    }

    /** 7.7 创建会话：categoryId 必填、title 可选（≤100 字符）。 */
    @PostMapping
    public ResponseEntity<ApiResponse<ChatSessionResponse>> create(
            @RequestBody ChatSessionCreateRequest createRequest, HttpServletRequest request) {
        ChatSession created = sessionService.create(createRequest.categoryId(), createRequest.title());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(ChatSessionResponse.from(created), requestId(request)));
    }

    @GetMapping("/{id}")
    public ApiResponse<ChatSessionResponse> get(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(ChatSessionResponse.from(sessionService.get(id)), requestId(request));
    }

    /** 7.7 删除会话及其消息与引用；"清空会话"与确认切换知识库时调用。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable UUID id, HttpServletRequest request) {
        sessionService.delete(id);
        return ApiResponse.ok(null, requestId(request));
    }

    @GetMapping("/{id}/messages")
    public ApiResponse<PageResponse<ChatMessageResponse>> messages(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        validatePagination(page, limit);
        var data = messageQueryService.messagePage(id, page, limit);
        return ApiResponse.ok(data, requestId(request));
    }

    /**
     * 7.7 发送问题。默认 SSE 流；?stream=false 阻塞返回完整消息（8.5 排障入口）。
     * 前置校验在流开始之前完成，失败返回 400/404 统一响应体。
     */
    @PostMapping(value = "/{id}/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Object sendMessage(
            @PathVariable UUID id,
            @RequestBody ChatQuestionRequest questionRequest,
            @RequestParam(defaultValue = "true") boolean stream,
            HttpServletResponse response,
            HttpServletRequest request) {
        String requestId = requestId(request);
        orchestration.precheck(id, questionRequest.question());
        if (!stream) {
            return nonStreamAnswer(id, questionRequest.question(), requestId);
        }
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        SseEmitter emitter = new SseEmitter(0L);
        SseChatSink sink = new SseChatSink(emitter, objectMapper, pingScheduler);
        chatStreamExecutor.execute(() -> orchestration.sendMessage(id, questionRequest.question(), requestId, sink));
        return emitter;
    }

    /** 8.5 非流式入口：阻塞收集，正常返回完整消息；失败抛 ApiException → 统一错误响应体。 */
    private Object nonStreamAnswer(UUID sessionId, String question, String requestId) {
        CollectingChatSink sink = new CollectingChatSink();
        orchestration.sendMessage(sessionId, question, requestId, sink);
        if (sink.getErrorCode() != null) {
            throw new ApiException(sink.getErrorCode(), sink.getErrorMessage());
        }
        if (sink.getMessageId() == null) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "会话处理未产生消息");
        }
        return ApiResponse.ok(messageQueryService.getMessage(sink.getMessageId()), requestId);
    }

    private void validatePagination(int page, int limit) {
        if (page < MIN_PAGE || limit < MIN_LIMIT || limit > MAX_LIMIT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法");
        }
    }

    private static String requestId(HttpServletRequest request) {
        return String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
    }
}
