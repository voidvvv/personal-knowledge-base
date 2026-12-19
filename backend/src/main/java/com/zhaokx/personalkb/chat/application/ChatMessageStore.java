package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.domain.ChatCitation;
import com.zhaokx.personalkb.chat.domain.ChatMessage;
import com.zhaokx.personalkb.chat.domain.ChatMessageRepository;
import com.zhaokx.personalkb.chat.domain.ChatCitationRepository;
import com.zhaokx.personalkb.chat.domain.ChatSessionRepository;
import com.zhaokx.personalkb.chat.domain.MessageRole;
import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.chat.domain.MessageStatus;
import com.zhaokx.personalkb.llm.ChatUsage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 消息与引用的落库（8.3 落库 + 6.3）。编排服务调用这里的短事务方法，
 * 避免数据库连接被整个模型流占住。用户消息先存（检索之前），助手消息在流结束后存。
 */
@Service
public class ChatMessageStore {

    private final ChatMessageRepository messageRepository;
    private final ChatCitationRepository citationRepository;
    private final ChatSessionRepository sessionRepository;

    public ChatMessageStore(ChatMessageRepository messageRepository,
            ChatCitationRepository citationRepository, ChatSessionRepository sessionRepository) {
        this.messageRepository = messageRepository;
        this.citationRepository = citationRepository;
        this.sessionRepository = sessionRepository;
    }

    /** 用户消息在检索之前保存；返回编号供助手消息显式关联（docs/05 §2.6）。同时刷新会话更新时间并回填标题（6.3）。 */
    @Transactional
    public UUID recordUserMessage(UUID sessionId, String question) {
        sessionRepository.refreshUpdated(sessionId);
        sessionRepository.backfillTitle(sessionId, ChatSessionService.titleFromQuestion(question));
        UUID id = UUID.randomUUID();
        ChatMessage user = new ChatMessage(id, sessionId, MessageRole.USER, question,
                MessageStatus.COMPLETE, null, null, null, null, null);
        messageRepository.insert(user);
        return id;
    }

    /** 助手消息正常结束：内容、模型、用量；引用写入 chat_citation（8.3）。 */
    @Transactional
    public void saveCompleteAnswer(UUID messageId, UUID sessionId, UUID replyToMessageId, String content,
            String model, ChatUsage usage, List<RetrievedChunk> sources) {
        verifySources(sessionId, sources);
        ChatMessage answer = new ChatMessage(messageId, sessionId, MessageRole.ASSISTANT, content,
                MessageStatus.COMPLETE, null, model,
                usage == null ? null : usage.promptTokens(),
                usage == null ? null : usage.completionTokens(), null, replyToMessageId);
        messageRepository.insert(answer);
        citationRepository.insertAll(toCitations(messageId, sources));
    }

    /** 助手消息失败/被中断：ABORTED 保留已生成的部分，ERROR 记录原因。 */
    @Transactional
    public boolean saveFailedAnswer(UUID messageId, UUID sessionId, UUID replyToMessageId, String partialContent,
            MessageStatus status, String errorMessage, List<RetrievedChunk> sources) {
        boolean readable = true;
        var files = sources.stream().filter(source ->
                source.sourceType() == com.zhaokx.personalkb.document.domain.SourceType.UPLOAD).toList();
        try {
            verifySources(sessionId, files);
        } catch (com.zhaokx.personalkb.common.api.ApiException revoked) {
            partialContent = "";
            readable = false;
        }
        messageRepository.insert(new ChatMessage(messageId, sessionId, MessageRole.ASSISTANT,
                partialContent == null ? "" : partialContent, status, errorMessage, null, null, null,
                null, replyToMessageId));
        if (partialContent != null && !partialContent.isEmpty()) {
            citationRepository.insertAll(toCitations(messageId, files));
        }
        return readable;
    }

    public void verifySources(UUID sessionId, List<RetrievedChunk> sources) {
        var files = sources.stream()
                .filter(source -> source.sourceType() == com.zhaokx.personalkb.document.domain.SourceType.UPLOAD)
                .map(RetrievedChunk::chunkId).collect(java.util.stream.Collectors.toSet());
        if (!files.isEmpty() && !citationRepository.canReadFiles(sessionId, files)) {
            throw new com.zhaokx.personalkb.common.api.ApiException(
                    com.zhaokx.personalkb.common.api.ErrorCode.NOT_FOUND, "文件引用已失效");
        }
    }

    private static List<ChatCitation> toCitations(UUID messageId, List<RetrievedChunk> sources) {
        List<ChatCitation> citations = new ArrayList<>();
        for (RetrievedChunk source : sources) {
            citations.add(new ChatCitation(messageId, source.rank(), source.chunkId(), source.documentId(),
                    source.documentTitle(), source.categoryName(), source.chunkIndex(),
                    source.content(), source.similarity(),
                    source.sourceType() == null ? null : source.sourceType().name(),
                    source.recordedAt()));
        }
        return citations;
    }
}
