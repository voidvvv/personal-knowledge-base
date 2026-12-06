package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.chat.application.ChatRetrievalService;
import org.junit.jupiter.api.Test;

/**
 * 16.11 候选放大公式：候选数 = min(RAG_CANDIDATE_LIMIT × 库数, 50)。
 * 公式照 16.9/16.11 字面实现，封顶对任意库数生效（配置 >50 时单库也封到 50）；
 * 默认 10 时单库与 v1 行为一致。
 */
class ChatRetrievalCandidateLimitTest {

    @Test
    void candidateLimit_scalesWithCategoryCount_andCapsAt50() {
        assertThat(ChatRetrievalService.candidateLimitFor(1, 10)).isEqualTo(10);
        assertThat(ChatRetrievalService.candidateLimitFor(2, 10)).isEqualTo(20);
        assertThat(ChatRetrievalService.candidateLimitFor(5, 10)).isEqualTo(50);
        assertThat(ChatRetrievalService.candidateLimitFor(10, 10)).isEqualTo(50);
        assertThat(ChatRetrievalService.candidateLimitFor(2, 3)).isEqualTo(6);
    }

    @Test
    void candidateLimit_rejectsZeroCategories() {
        assertThatThrownBy(() -> ChatRetrievalService.candidateLimitFor(0, 10))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
