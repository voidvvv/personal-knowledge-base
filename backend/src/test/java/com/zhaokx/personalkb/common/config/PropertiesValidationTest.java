package com.zhaokx.personalkb.common.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
        assertThatThrownBy(() -> new RagProperties(true, 5, 10, 0.5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RAG_TOP_K");
    }
}
