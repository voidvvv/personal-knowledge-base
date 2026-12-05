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
 * 8.3 检索第 3 步：内容完全相同的切片只保留相似度最高的一个；编号从 1 连续递增。
 */
class ChatRetrievalDedupTest {

    private static Chunk chunk(UUID id, String content) {
        return new Chunk(id, UUID.randomUUID(), UUID.randomUUID(), 0, null, content, content.length(), "m", 1024, null);
    }

    @Test
    void dedup_keepsHighestSimilarityForIdenticalContent() {
        UUID sharedId = UUID.randomUUID();
        List<RelevantChunk> rows = List.of(
                new RelevantChunk(chunk(sharedId, "相同内容"), "文档A", 0.9),
                new RelevantChunk(chunk(UUID.randomUUID(), "相同内容"), "文档B", 0.95),
                new RelevantChunk(chunk(UUID.randomUUID(), "不同内容"), "文档C", 0.7));
        List<RetrievedChunk> result = ChatRetrievalService.rank(ChatRetrievalService.dedupByContent(rows));
        assertThat(result).hasSize(2);
        assertThat(result.getFirst().chunkId()).isEqualTo(rows.get(1).chunk().id());
        assertThat(result.getFirst().similarity()).isEqualTo(0.95f);
        assertThat(result.get(1).rank()).isEqualTo(2);
    }
}
