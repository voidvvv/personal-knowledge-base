package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.domain.ChatSession;
import com.zhaokx.personalkb.chat.domain.ChatSessionRepository;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 7.7/16.11 会话生命周期：创建（校验知识库 id 数组）、详情、删除、保留期清理（8.6）。
 * 知识库存在性与名称查询直接读 kb_category 表——chat 模块按 4.2 不允许
 * 依赖 category 模块，库表是共享契约。
 */
@Service
public class ChatSessionService {

    public static final int TITLE_MAX_LENGTH = 100;
    /** 16.11：一个会话最多绑定 10 个知识库。 */
    public static final int MAX_CATEGORIES = 10;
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

    /**
     * 16.11 创建会话：categoryIds 必填 1–10 个（去重后校验存在性与数量上限）。
     */
    @Transactional
    public ChatSession create(List<UUID> rawCategoryIds, String rawTitle) {
        List<UUID> categoryIds = normalizeCategoryIds(rawCategoryIds);
        requireCategoriesExist(categoryIds);
        String title = normalizeTitle(rawTitle);
        ChatSession session = new ChatSession(UUID.randomUUID(), categoryIds, title, null, null);
        sessionRepository.insert(session);
        sessionRepository.insertCategoryBindings(session.id(), categoryIds);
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

    /**
     * 8.6 定期清理：本轮事务最多删一个批次（CLEANUP_BATCH_SIZE=1000），还有更多就
     * 留到下一次执行（F5：单批一个事务，避免大清理长事务）。返回删除数供任务日志。
     */
    @Transactional
    public int cleanupExpired(int retentionDays) {
        return sessionRepository.deleteExpired(retentionDays, CLEANUP_BATCH_SIZE);
    }

    /** 6.3：未指定标题时取第一个问题的前 30 个字符。 */
    static String titleFromQuestion(String question) {
        String stripped = question.strip();
        return stripped.length() <= TITLE_FROM_QUESTION_LENGTH
                ? stripped : stripped.substring(0, TITLE_FROM_QUESTION_LENGTH);
    }

    /**
     * 系统提示需要知识库名称（8.3/16.11 多库表述）；会话创建时已校验存在。
     * 按名称升序返回，保证同一绑定集合的提示稳定（16.11 未约定顺序，取确定性排序）。
     */
    @Transactional(readOnly = true)
    public List<String> categoryNames(List<UUID> categoryIds) {
        if (categoryIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql("""
                SELECT name FROM kb_category WHERE id IN (:ids) ORDER BY name
                """)
                .param("ids", categoryIds)
                .query(String.class)
                .list();
    }

    /** 16.11：会话绑定数为 0（库被删光）时拒绝提问；错误码 VALIDATION_FAILED。 */
    @Transactional(readOnly = true)
    public void requireNonEmptyBindings(UUID sessionId) {
        if (sessionRepository.countCategoryBindings(sessionId) == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "会话未绑定任何知识库，无法提问，请重新选择知识库");
        }
    }

    /** 16.11：id 数组规范化——null/空校验、数量上限（按原始数组）、去重（保持顺序）。 */
    private List<UUID> normalizeCategoryIds(List<UUID> rawCategoryIds) {
        if (rawCategoryIds == null || rawCategoryIds.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "categoryIds 必填",
                    List.of(new FieldError("categoryIds", "必填，1-10 个")));
        }
        if (rawCategoryIds.size() > MAX_CATEGORIES) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "最多选择 " + MAX_CATEGORIES + " 个知识库");
        }
        for (UUID id : rawCategoryIds) {
            if (id == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "categoryIds 含空值",
                        List.of(new FieldError("categoryIds", "不能含空值")));
            }
        }
        return List.copyOf(new LinkedHashSet<>(rawCategoryIds));
    }

    /** 知识库必须全部存在（7.7 创建会话的请求体 categoryIds 每项必填）。 */
    private void requireCategoriesExist(List<UUID> categoryIds) {
        Integer found = jdbcClient.sql("""
                SELECT count(*) FROM kb_category WHERE id IN (:ids)
                """)
                .param("ids", categoryIds)
                .query(Integer.class)
                .single();
        if (found == null || found != categoryIds.size()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "知识库不存在");
        }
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

    private ChatSession requireSession(UUID id) {
        return sessionRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "会话不存在"));
    }
}
