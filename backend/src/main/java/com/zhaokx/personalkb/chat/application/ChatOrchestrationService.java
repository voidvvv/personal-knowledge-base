package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.domain.ChatMessage;
import com.zhaokx.personalkb.chat.domain.ChatMessageRepository;
import com.zhaokx.personalkb.chat.domain.ChatSession;
import com.zhaokx.personalkb.chat.domain.ChatSessionRepository;
import com.zhaokx.personalkb.chat.domain.MessageRole;
import com.zhaokx.personalkb.chat.domain.MessageStatus;
import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.ChatProperties;
import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatStreamHandle;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatUsage;
import com.zhaokx.personalkb.llm.LlmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 8.3 会话编排：保存用户消息 → 查询改写与检索 → 发 sources → 拼 prompt →
 * 流式调用模型（delta 逐段转发、用量与结束原因透传）→ 落库与终态事件。
 * 错误按 8.3 错误表处理；用户断开停止上游并把已生成部分存为 ABORTED。
 */
@Service
public class ChatOrchestrationService {

    private static final Logger log = LoggerFactory.getLogger(ChatOrchestrationService.class);
    private static final String CHAT_MODEL_FALLBACK = "unknown";
    /** 8.3 系统提示规则 1 的固定文案：零命中时不调用生成模型，直接以这句结束并落库。 */
    static final String NO_HIT_ANSWER = "知识库中未检索到相关内容";

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final ChatMessageStore messageStore;
    private final ChatRetrievalService retrievalService;
    private final PromptAssembler promptAssembler;
    private final ChatGateway chatGateway;
    private final ChatSessionService sessionService;
    private final ChatProperties chatProperties;
    private final com.zhaokx.personalkb.common.config.DeepSeekProperties deepSeekProperties;

    public ChatOrchestrationService(ChatSessionRepository sessionRepository,
            ChatMessageRepository messageRepository, ChatMessageStore messageStore,
            ChatRetrievalService retrievalService, PromptAssembler promptAssembler,
            ChatGateway chatGateway, ChatSessionService sessionService,
            ChatProperties chatProperties,
            com.zhaokx.personalkb.common.config.DeepSeekProperties deepSeekProperties) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.messageStore = messageStore;
        this.retrievalService = retrievalService;
        this.promptAssembler = promptAssembler;
        this.chatGateway = chatGateway;
        this.sessionService = sessionService;
        this.chatProperties = chatProperties;
        this.deepSeekProperties = deepSeekProperties;
    }

    /**
     * 驱动一次完整回答。前置校验（会话存在、问题 1–maxQuestionChars 字符）
     * 在流开始之前完成——失败走普通 HTTP 错误响应（7.7）。
     */
    public void sendMessage(UUID sessionId, String question, String requestId, ChatSink sink) {
        ChatSession session = requireSession(sessionId);
        validateQuestion(question);
        sessionService.requireNonEmptyBindings(sessionId);
        UUID assistantId = UUID.randomUUID();
        List<RetrievedChunk> activeSources = List.of();
        UUID userMessageId = null;
        StringBuilder partialContent = new StringBuilder();
        AtomicReference<ChatStreamHandle> upstreamHandle = new AtomicReference<>();
        try {
            List<PromptAssembler.HistoryPair> history = loadHistory(sessionId);
            userMessageId = messageStore.recordUserMessage(sessionId, question);
            sink.onAbort(() -> cancel(upstreamHandle));
            // 17.3 末尾/17.6.1：“现在”在一次请求里只取一次，时间解析、检索条件、
            // 提示词里的当前时间（17.7，第三批）都用这一个值
            Instant now = Instant.now();
            ChatRetrievalService.RetrievalResult retrieval =
                    retrievalService.retrieve(session.categoryIds(), question, history, now);
            activeSources = retrieval.sources();
            messageStore.verifySources(sessionId, activeSources);
            sink.sendSources(retrieval.sources(), retrieval.timeFilter());
            // docs/05 §3：零命中由服务端结束并保存，不调用生成模型（也不产生模型用量）。
            if (retrieval.sources().isEmpty()) {
                sink.sendDelta(NO_HIT_ANSWER, assistantId);
                messageStore.saveCompleteAnswer(assistantId, sessionId, userMessageId, NO_HIT_ANSWER,
                        null, null, List.of());
                sink.sendDone(assistantId, null, requestId);
                return;
            }
            String systemPrompt = promptAssembler.systemPrompt(sessionService.categoryNames(session.categoryIds()));
            String finalUserMessage = promptAssembler.finalUserMessage(question, retrieval.sources(), retrieval.now());
            ChatRequest chatRequest = new ChatRequest(systemPrompt,
                    promptAssembler.buildTurns(history, finalUserMessage));
            chatGateway.stream(chatRequest, streamListener(sessionId, assistantId, userMessageId,
                    partialContent, upstreamHandle, retrieval.sources(), sink, requestId));
        } catch (LlmException ex) {
            finishFailure(assistantId, sessionId, userMessageId, partialContent.toString(), activeSources,
                    ex.getErrorCode(), ex.getMessage(), sink, requestId);
        } catch (RuntimeException ex) {
            if (ex instanceof ApiException) {
                partialContent.setLength(0);
            }
            log.error("会话处理异常 sessionId={}", sessionId, ex);
            finishFailure(assistantId, sessionId, userMessageId, partialContent.toString(), activeSources,
                    ErrorCode.INTERNAL_ERROR, "服务内部错误，请稍后重试", sink, requestId);
        } finally {
            sink.complete();
        }
    }

    private static void cancel(AtomicReference<ChatStreamHandle> upstreamHandle) {
        ChatStreamHandle handle = upstreamHandle.get();
        if (handle != null) {
            handle.cancel();
        }
    }

    private ChatSession requireSession(UUID id) {
        return sessionRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "会话不存在"));
    }

    /** 流开始之前的校验（7.7：校验失败、会话不存在、绑定数为 0 走普通 HTTP 错误响应）。 */
    public void precheck(UUID sessionId, String question) {
        requireSession(sessionId);
        validateQuestion(question);
        sessionService.requireNonEmptyBindings(sessionId);
    }

    /** 7.7：question 必填、1–CHAT_MAX_QUESTION_CHARS 字符。 */
    private void validateQuestion(String question) {
        if (question == null || question.strip().isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "问题不能为空",
                    List.of(new com.zhaokx.personalkb.common.api.FieldError("question", "必填")));
        }
        if (question.length() > chatProperties.maxQuestionChars()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "问题最长 " + chatProperties.maxQuestionChars() + " 个字符");
        }
    }

    /** 终态落库 + 终态事件：连接还活着按 ERROR（发出 error 事件），已断开按 ABORTED。 */
    private void finishFailure(UUID assistantId, UUID sessionId, UUID replyToMessageId, String partialContent,
            List<RetrievedChunk> sources, ErrorCode code, String userMessage, ChatSink sink, String requestId) {
        if (sink.isActive()) {
            boolean readable = messageStore.saveFailedAnswer(assistantId, sessionId, replyToMessageId, partialContent,
                    MessageStatus.ERROR, userMessage, sources);
            sink.sendError(readable ? code : ErrorCode.FILE_SOURCE_REVOKED,
                    readable ? userMessage : "文件引用已失效，已清除临时回答", requestId);
        } else {
            messageStore.saveFailedAnswer(assistantId, sessionId, replyToMessageId, partialContent,
                    MessageStatus.ABORTED, null, sources);
        }
    }

    /** 8.3 流式回调：转发 delta、落库与终态事件（onStart 保存上游句柄供取消）。 */
    private ChatStreamListener streamListener(UUID sessionId, UUID assistantId, UUID replyToMessageId,
            StringBuilder partialContent, AtomicReference<ChatStreamHandle> upstreamHandle,
            List<RetrievedChunk> sources, ChatSink sink, String requestId) {
        return new ChatStreamListener() {
            @Override
            public void onStart(ChatStreamHandle handle) {
                upstreamHandle.set(handle);
            }

            @Override
            public void onDelta(String text) {
                try {
                    messageStore.verifySources(sessionId, sources);
                } catch (RuntimeException revoked) {
                    partialContent.setLength(0);
                    cancel(upstreamHandle);
                    throw revoked;
                }
                partialContent.append(text);
                if (!sink.isActive()) {
                    return;
                }
                try {
                    sink.sendDelta(text, assistantId);
                } catch (RuntimeException ex) {
                    // 发送失败即用户断开，断开处理已在 sink 内完成
                }
            }

            @Override
            public void onComplete(ChatUsage usage) {
                messageStore.saveCompleteAnswer(assistantId, sessionId, replyToMessageId,
                        partialContent.toString(), chatModelName(), usage, sources);
                sink.sendDone(assistantId, usage, requestId);
            }

            @Override
            public void onError(LlmException ex) {
                finishFailure(assistantId, sessionId, replyToMessageId, partialContent.toString(), sources,
                        ex.getErrorCode(), ex.getMessage(), sink, requestId);
            }
        };
    }

    /**
     * 8.3 历史：docs/05 §2.6 先按显式关联 reply_to_message_id 配对（同一会话乱序完成也配不错）；
     * 历史行没有关联时回退到「用户消息 + 其后紧接的 COMPLETE 助手消息」的旧规则。
     * 按用户消息记录时间排序，只保留最近 N 轮。
     */
    private List<PromptAssembler.HistoryPair> loadHistory(UUID sessionId) {
        int fetchLimit = chatProperties.historyRounds() * 6;
        List<ChatMessage> messages = messageRepository.findRecentMessages(sessionId, fetchLimit);
        Map<UUID, ChatMessage> usersById = new java.util.HashMap<>();
        for (ChatMessage message : messages) {
            if (message.role() == MessageRole.USER) {
                usersById.put(message.id(), message);
            }
        }
        Set<UUID> pairedUsers = new java.util.HashSet<>();
        List<Map.Entry<ChatMessage, ChatMessage>> pairs = new ArrayList<>();
        for (ChatMessage message : messages) {
            if (message.role() == MessageRole.ASSISTANT && message.status() == MessageStatus.COMPLETE
                    && message.replyToMessageId() != null) {
                ChatMessage user = usersById.get(message.replyToMessageId());
                if (user != null && pairedUsers.add(user.id())) {
                    pairs.add(Map.entry(user, message));
                }
            }
        }
        for (int i = 0; i + 1 < messages.size(); i++) {
            ChatMessage current = messages.get(i);
            ChatMessage next = messages.get(i + 1);
            if (current.role() == MessageRole.USER && next.role() == MessageRole.ASSISTANT
                    && next.status() == MessageStatus.COMPLETE && next.replyToMessageId() == null
                    && pairedUsers.add(current.id())) {
                pairs.add(Map.entry(current, next));
                i++;
            }
        }
        pairs.sort(java.util.Comparator
                .comparing((Map.Entry<ChatMessage, ChatMessage> pair) -> pair.getKey().createdAt())
                .thenComparing(pair -> pair.getKey().id()));
        List<PromptAssembler.HistoryPair> history = pairs.stream()
                .map(pair -> new PromptAssembler.HistoryPair(pair.getKey().content(), pair.getValue().content()))
                .toList();
        int from = Math.max(0, history.size() - chatProperties.historyRounds());
        return history.subList(from, history.size());
    }

    private String chatModelName() {
        return deepSeekProperties == null ? CHAT_MODEL_FALLBACK : deepSeekProperties.chatModel();
    }
}
