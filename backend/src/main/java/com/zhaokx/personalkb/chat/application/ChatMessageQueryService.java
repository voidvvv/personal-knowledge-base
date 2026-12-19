package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.api.ChatCitationResponse;
import com.zhaokx.personalkb.chat.api.ChatMessageResponse;
import com.zhaokx.personalkb.chat.domain.ChatCitation;
import com.zhaokx.personalkb.chat.domain.ChatMessage;
import com.zhaokx.personalkb.chat.domain.ChatMessageRepository;
import com.zhaokx.personalkb.chat.domain.ChatCitationRepository;
import com.zhaokx.personalkb.chat.domain.MessageRole;
import com.zhaokx.personalkb.common.api.PageResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 7.7 消息查询（供自动化测试与排障）。助手消息带 citations。
 */
@Service
public class ChatMessageQueryService {

    private final ChatMessageRepository messageRepository;
    private final ChatCitationRepository citationRepository;

    public ChatMessageQueryService(ChatMessageRepository messageRepository,
            ChatCitationRepository citationRepository) {
        this.messageRepository = messageRepository;
        this.citationRepository = citationRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<ChatMessageResponse> messagePage(UUID sessionId, int page, int limit) {
        long total = messageRepository.countBySession(sessionId);
        List<ChatMessage> messages =
                messageRepository.findBySession(sessionId, (page - 1) * limit, limit);
        List<UUID> assistantIds = messages.stream()
                .filter(m -> m.role() == MessageRole.ASSISTANT)
                .map(ChatMessage::id)
                .toList();
        java.util.Map<UUID, List<ChatCitation>> citationsByMessage = citationRepository.findByMessages(assistantIds)
                .stream()
                .collect(Collectors.groupingBy(ChatCitation::messageId));
        java.util.Set<UUID> existingDocs = existingDocumentIds(citationsByMessage);
        List<ChatMessageResponse> items = new ArrayList<>();
        for (ChatMessage message : messages) {
            items.add(toResponse(message, citationsByMessage, existingDocs));
        }
        return new PageResponse<>(items, total, page, limit);
    }

    @Transactional(readOnly = true)
    public ChatMessageResponse getMessage(UUID messageId) {
        ChatMessage message = messageRepository.findById(messageId)
                .orElseThrow(() -> new com.zhaokx.personalkb.common.api.ApiException(
                        com.zhaokx.personalkb.common.api.ErrorCode.NOT_FOUND, "消息不存在"));
        List<ChatCitation> citations = citationRepository.findByMessage(messageId);
        java.util.Set<UUID> existingDocs = existingDocumentIds(java.util.Map.of(messageId, citations));
        return toResponse(message, java.util.Map.of(messageId, citations), existingDocs);
    }

    private java.util.Set<UUID> existingDocumentIds(java.util.Map<UUID, List<ChatCitation>> citationsByMessage) {
        java.util.Set<UUID> documentIds = citationsByMessage.values().stream()
                .flatMap(List::stream)
                .map(ChatCitation::documentId)
                .collect(Collectors.toSet());
        return citationRepository.existingDocumentIds(documentIds);
    }

    private ChatMessageResponse toResponse(ChatMessage message,
            java.util.Map<UUID, List<ChatCitation>> citationsByMessage,
            java.util.Set<UUID> existingDocs) {
        List<ChatCitation> citations = citationsByMessage.getOrDefault(message.id(), List.of());
        // docs/05 §3：编号引用做范围校验；召回资料全部保留，referenced 标出实际被引用的那些。
        java.util.Set<Integer> referencedRanks =
                CitationReferenceParser.referencedRanks(message.content(), citations.size());
        return new ChatMessageResponse(
                message.id(),
                message.sessionId(),
                message.role().name(),
                citations.stream().anyMatch(c -> "UNAVAILABLE".equals(c.fileState())
                        || (c.fileState() != null && !existingDocs.contains(c.documentId())))
                        ? "来源文件已失效，该回答已隐藏" : message.content(),
                message.status().name(),
                message.errorMessage(),
                message.model(),
                message.promptTokens() == null ? null
                        : new ChatMessageResponse.Usage(message.promptTokens(), message.completionTokens()),
                citations.stream()
                        .map(citation -> ChatCitationResponse.from(citation,
                                existingDocs.contains(citation.documentId()),
                                referencedRanks.contains(citation.rank())))
                        .toList(),
                message.createdAt());
    }
}
