package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.domain.ChatSession;
import com.zhaokx.personalkb.chat.domain.ChatSessionRepository;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 7.7 会话生命周期：创建（校验知识库存在）、详情、删除、保留期清理（8.6）。
 * 知识库存在性与名称查询直接读 kb_category 表——chat 模块按 4.2 不允许
 * 依赖 category 模块，库表是共享契约。
 */
@Service
public class ChatSessionService {

    public static final int TITLE_MAX_LENGTH = 100;
    /** 未指定标题时的占位空串；第一条消息发送时回填为问题前 30 字符（6.3）。 */
    public static final String TITLE_UNSET = "";
    static final int TITLE_FROM_QUESTION_LENGTH = 30;
    /** 8.6：清理任务一次最多删除 1000 个会话。 */
    static final int CLEANUP_BATCH_SIZE = 1000;

    private final ChatSessionRepository sessionRepository;
    private final JdbcClient jdbcClient;

    public ChatSessionService(ChatSessionRepository sessionRepository, JdbcClient jdbcClient) {
        this.sessionRepository = sessionRepository;
        this.jdbcClient = jdbcClient;
    }

    @Transactional
    public ChatSession create(UUID categoryId, String rawTitle) {
        String title = normalizeTitle(rawTitle);
        requireCategory(categoryId);
        ChatSession session = new ChatSession(UUID.randomUUID(), categoryId, title, null, null);
        sessionRepository.insert(session);
        return sessionRepository.findById(session.id()).orElseThrow();
    }

    @Transactional(readOnly = true)
    public ChatSession get(UUID id) {
        return requireSession(id);
    }

    @Transactional
    public void delete(UUID id) {
        requireSession(id);
        sessionRepository.delete(id);
    }

    /** 8.6 定期清理：返回本轮删除的会话数（供任务日志）。 */
    @Transactional
    public int cleanupExpired(int retentionDays) {
        int total = 0;
        while (true) {
            int deleted = sessionRepository.deleteExpired(retentionDays, CLEANUP_BATCH_SIZE);
            total += deleted;
            if (deleted < CLEANUP_BATCH_SIZE) {
                return total;
            }
        }
    }

    /** 6.3：未指定标题时取第一个问题的前 30 个字符。 */
    static String titleFromQuestion(String question) {
        String stripped = question.strip();
        return stripped.length() <= TITLE_FROM_QUESTION_LENGTH ? stripped : stripped.substring(0, TITLE_FROM_QUESTION_LENGTH);
    }

    /** 系统提示需要知识库名称（8.3）；会话创建时已校验存在。 */
    @Transactional(readOnly = true)
    public String categoryName(UUID categoryId) {
        return jdbcClient.sql("SELECT name FROM kb_category WHERE id = :id")
                .param("id", categoryId)
                .query(String.class)
                .optional()
                .orElse("");
    }

    private String normalizeTitle(String rawTitle) {
        if (rawTitle == null) {
            return TITLE_UNSET;
        }
        String title = rawTitle.strip();
        if (title.isEmpty()) {
            return TITLE_UNSET;
        }
        if (title.length() > TITLE_MAX_LENGTH) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "标题最长 " + TITLE_MAX_LENGTH + " 个字符");
        }
        return title;
    }

    /** 知识库必须存在（7.7 创建会话的请求体 categoryId 必填）。 */
    private void requireCategory(UUID categoryId) {
        if (categoryId == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "categoryId 必填",
                    java.util.List.of(new com.zhaokx.personalkb.common.api.FieldError("categoryId", "必填")));
        }
        boolean exists = Boolean.TRUE.equals(jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM kb_category WHERE id = :id)")
                .param("id", categoryId)
                .query(Boolean.class)
                .single());
        if (!exists) {
            throw new ApiException(ErrorCode.NOT_FOUND, "知识库不存在");
        }
    }

    private ChatSession requireSession(UUID id) {
        return sessionRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "会话不存在"));
    }
}
