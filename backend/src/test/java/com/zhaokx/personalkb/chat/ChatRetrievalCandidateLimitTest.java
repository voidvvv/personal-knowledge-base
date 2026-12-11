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

    /** 17.11：备忘限额 0 = 不限，大于 RAG_TOP_K 等同不限；两种情况给 SQL 传 null。 */
    @Test
    void effectiveMemoMax_zeroOrAboveTopK_meansUnlimited() {
        var service = new ChatRetrievalService(null, null, null,
                new com.zhaokx.personalkb.chat.application.RetrievalReadService(null),
                new com.zhaokx.personalkb.common.config.RagProperties(
                        true, 10, 5, 0.5, 0.5, 0, true, java.util.List.of("周")));
        assertThat(service.effectiveMemoMax()).isNull();

        var limited = new ChatRetrievalService(null, null, null,
                new com.zhaokx.personalkb.chat.application.RetrievalReadService(null),
                new com.zhaokx.personalkb.common.config.RagProperties(
                        true, 10, 5, 0.5, 0.5, 2, true, java.util.List.of("周")));
        assertThat(limited.effectiveMemoMax()).isEqualTo(2);

        var aboveTopK = new ChatRetrievalService(null, null, null,
                new com.zhaokx.personalkb.chat.application.RetrievalReadService(null),
                new com.zhaokx.personalkb.common.config.RagProperties(
                        true, 10, 5, 0.5, 0.5, 6, true, java.util.List.of("周")));
        assertThat(aboveTopK.effectiveMemoMax()).isNull();
    }
}
