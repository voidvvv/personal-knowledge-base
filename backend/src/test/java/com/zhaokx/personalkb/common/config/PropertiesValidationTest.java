package com.zhaokx.personalkb.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 10.4 第 5 条：数值型配置范围校验（紧凑构造器）。
 */
class PropertiesValidationTest {

    @Test
    void chunkOverlap_mustBeLessThanMax() {
        assertThatThrownBy(() -> new ChunkProperties(600, 1000, 1000))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CHUNK_OVERLAP_CHARS");
    }

    @Test
    void ragTopK_mustNotExceedCandidateLimit() {
        assertThatThrownBy(() -> new RagProperties(true, 5, 10, 0.5, 0.5, 0, true, List.of("周")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RAG_TOP_K");
    }

    @Test
    void rateLimitPerMinute_mustBePositive() {
        assertThatThrownBy(() -> new RateLimitProperties(0, 1, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RATE_LIMIT_");
    }

    @Test
    void chatHistoryRounds_mustBeNonNegative() {
        assertThatThrownBy(() -> new ChatProperties(-1, 100, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CHAT_HISTORY_ROUNDS");
    }

    @Test
    void chatMaxQuestionChars_mustBePositive() {
        assertThatThrownBy(() -> new ChatProperties(1, 0, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CHAT_MAX_QUESTION_CHARS");
    }

    @Test
    void ingestValues_mustBePositive() {
        assertThatThrownBy(() -> new IngestProperties(0, 1, 1, 900000))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("INGEST_");
        assertThatThrownBy(() -> new IngestProperties(20, 5, 2, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("INGEST_INSPECTION_INTERVAL_MS");
    }

    @Test
    void webIngestMaxRedirects_mustBeNonNegative() {
        assertThatThrownBy(() -> new WebIngestProperties(true, -1, 5, 15, 1024L, 60, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("WEB_INGEST_MAX_REDIRECTS");
    }

    @Test
    void webIngestMaxFetchDuration_mustBePositive() {
        assertThatThrownBy(() -> new WebIngestProperties(true, 3, 5, 15, 1024L, 0, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("WEB_INGEST_MAX_FETCH_DURATION_SECONDS");
    }

    @Test
    void webIngestNullHosts_normalizedToEmptyImmutableList() {
        var properties = new WebIngestProperties(true, 3, 5, 15, 1024L, 60, null);
        assertThat(properties.extraBlockedHosts()).isEmpty();
    }

    @Test
    void memoImageValues_mustBePositive() {
        assertThatThrownBy(() -> new MemoProperties(4000, 0, 9, 1073741824L, true, 3, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_IMAGE_MAX_BYTES");
        assertThatThrownBy(() -> new MemoProperties(4000, 10485760L, 0, 1073741824L, true, 3, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_MAX_IMAGES_PER_MEMO");
        assertThatThrownBy(() -> new MemoProperties(4000, 10485760L, 9, 0, true, 3, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_IMAGE_MIN_FREE_BYTES");
    }

    @Test
    void memoVisionValues_mustBeValid() {
        assertThatThrownBy(() -> new MemoVisionProperties(
                true, " ", 60, 300, 300_000L, true, 24, 86_400_000L, 600_000L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_VISION_MODEL");
        assertThatThrownBy(() -> new MemoVisionProperties(
                true, "glm", 0, 300, 300_000L, true, 24, 86_400_000L, 600_000L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_VISION_TIMEOUT_SECONDS");
        assertThatThrownBy(() -> new MemoVisionProperties(
                true, "glm", 60, 0, 300_000L, true, 24, 86_400_000L, 600_000L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_IMAGE_RECOGNITION_CLAIM_TIMEOUT_SECONDS");
        assertThatThrownBy(() -> new MemoVisionProperties(
                true, "glm", 60, 300, 0L, true, 24, 86_400_000L, 600_000L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_IMAGE_RECOGNITION_INSPECTION_INTERVAL_MS");
        assertThatThrownBy(() -> new MemoVisionProperties(
                true, "glm", 60, 300, 300_000L, true, 0, 86_400_000L, 600_000L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_IMAGE_ORPHAN_GRACE_HOURS");
        assertThatThrownBy(() -> new MemoVisionProperties(
                true, "glm", 60, 300, 300_000L, true, 24, 0L, 600_000L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_IMAGE_ORPHAN_CLEANUP_INTERVAL_MS");
    }

    @Test
    void memoOrganizeValues_mustBeInRange() {
        assertThatThrownBy(() -> new MemoProperties(4000, 10485760L, 9, 1073741824L, true, 0, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_ORGANIZE_SIMILAR_COUNT");
        assertThatThrownBy(() -> new MemoProperties(4000, 10485760L, 9, 1073741824L, true, 11, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_ORGANIZE_SIMILAR_COUNT");
        assertThatThrownBy(() -> new MemoProperties(4000, 10485760L, 9, 1073741824L, true, 3, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MEMO_ORGANIZE_TIMEOUT_SECONDS");
    }
}
