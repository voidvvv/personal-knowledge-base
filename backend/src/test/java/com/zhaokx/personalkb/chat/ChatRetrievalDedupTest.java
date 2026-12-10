package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.chat.application.ChatRetrievalService;
import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.document.domain.Chunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RelevantChunk;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 8.3/16.9 检索第 3 步：内容完全相同的切片只保留相似度最高的一个；
 * 相似度并列时按 chunk id 升序（16.9）；编号从 1 连续递增。
 */
class ChatRetrievalDedupTest {

    private static Chunk chunk(UUID id, String content) {
        return new Chunk(id, UUID.randomUUID(), UUID.randomUUID(), 0, null, content, content.length(), "m", 1024, null);
    }

    private static RelevantChunk row(Chunk chunk, double similarity) {
        return new RelevantChunk(chunk, "文档", "库名", similarity, null, null);
    }

    @Test
    void dedup_keepsHighestSimilarityForIdenticalContent() {
        UUID sharedId = UUID.randomUUID();
        List<RelevantChunk> rows = List.of(
                row(chunk(sharedId, "相同内容"), 0.9),
                row(chunk(UUID.randomUUID(), "相同内容"), 0.95),
                row(chunk(UUID.randomUUID(), "不同内容"), 0.7));
        List<RetrievedChunk> result = ChatRetrievalService.rank(ChatRetrievalService.dedupByContent(rows));
        assertThat(result).hasSize(2);
        assertThat(result.getFirst().chunkId()).isEqualTo(rows.get(1).chunk().id());
        assertThat(result.getFirst().similarity()).isEqualTo(0.95f);
        assertThat(result.get(1).rank()).isEqualTo(2);
    }

    /** 16.9：相似度并列时按 chunk id 升序（两个不同内容的切片，相似度相同）。 */
    @Test
    void dedup_ordersTiesByChunkIdAscending() {
        UUID lowerId = UUID.fromString("10000000-0000-0000-0000-000000000001");
        UUID higherId = UUID.fromString("20000000-0000-0000-0000-000000000002");
        List<RelevantChunk> rows = List.of(
                row(chunk(higherId, "内容乙"), 0.8),
                row(chunk(lowerId, "内容甲"), 0.8));
        List<RetrievedChunk> result = ChatRetrievalService.rank(ChatRetrievalService.dedupByContent(rows));
        assertThat(result.getFirst().chunkId()).isEqualTo(lowerId);
        assertThat(result.get(1).chunkId()).isEqualTo(higherId);
        assertThat(result.get(0).rank()).isEqualTo(1);
        assertThat(result.get(1).rank()).isEqualTo(2);
    }
}
