package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.chat.application.ChatRetrievalService;
import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.document.domain.Chunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RelevantChunk;
import com.zhaokx.personalkb.document.domain.ContextFact;
import com.zhaokx.personalkb.document.domain.SourceType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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

    private static RelevantChunk memoRow(UUID documentId, String content, double similarity,
            int version, Instant validFrom, Instant validUntil) {
        Chunk c = new Chunk(UUID.randomUUID(), documentId, UUID.randomUUID(), 0, null, content,
                content.length(), "stub-embedding", 1024, null);
        return new RelevantChunk(c, "备忘", "备忘", similarity, SourceType.MEMO,
                validFrom, version, validFrom, validUntil);
    }

    private static ContextFact fact(UUID documentId, UUID factId) {
        return new ContextFact(factId, documentId, "项目甲", "值班电话", "PHONE", "13800000000",
                Instant.parse("2026-01-01T00:00:00Z"), null, Instant.parse("2026-01-01T00:00:00Z"),
                0, 0, 4, "原文");
    }

    /** docs/05 §3：去重身份要保留不同版本与有效区间，不能按裸内容合并。 */
    @Test
    void dedupBeforeTopK_preservesDifferentVersionsAndIntervals() {
        UUID documentId = UUID.randomUUID();
        RelevantChunk v0 = memoRow(documentId, "同一段文案", 0.9, 0, null, null);
        RelevantChunk v1 = memoRow(documentId, "同一段文案", 0.85, 1, null, null);
        assertThat(ChatRetrievalService.dedupForTopK(List.of(v0, v1), Map.of(), 5)).hasSize(2);

        RelevantChunk open = memoRow(documentId, "同一段文案", 0.9, 0, null, null);
        RelevantChunk closed = memoRow(documentId, "同一段文案", 0.8, 0,
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-02-01T00:00:00Z"));
        assertThat(ChatRetrievalService.dedupForTopK(List.of(open, closed), Map.of(), 5)).hasSize(2);

        // 同内容、同版本、同区间的重复切片仍然合并
        assertThat(ChatRetrievalService.dedupForTopK(
                List.of(memoRow(documentId, "同一段文案", 0.9, 0, null, null),
                        memoRow(documentId, "同一段文案", 0.8, 0, null, null)),
                Map.of(), 5)).hasSize(1);
    }

    /** docs/05 §3：同一段文案承载不同事实时不能被去重抹掉。 */
    @Test
    void dedupBeforeTopK_preservesDifferentFacts() {
        UUID documentId = UUID.randomUUID();
        ContextFact first = fact(documentId, UUID.randomUUID());
        ContextFact second = fact(documentId, UUID.randomUUID());
        RelevantChunk row = memoRow(documentId, "同一段文案", 0.9, 0, null, null);
        assertThat(ChatRetrievalService.dedupForTopK(List.of(row), Map.of(documentId, List.of(first)), 5))
                .hasSize(1);
        List<RetrievedChunk> both = ChatRetrievalService.dedupForTopK(List.of(row),
                Map.of(documentId, List.of(first, second)), 5);
        assertThat(both).hasSize(1);
        assertThat(both.getFirst().facts()).hasSize(2);
    }

    /** docs/05 §3：去重之后再截 topK——重复候选不会占掉最终名额。 */
    @Test
    void dedupBeforeTopK_truncatesOnlyAfterDedup() {
        UUID documentId = UUID.randomUUID();
        List<RelevantChunk> rows = List.of(
                memoRow(documentId, "重复内容", 0.99, 0, null, null),
                memoRow(documentId, "重复内容", 0.98, 0, null, null),
                memoRow(documentId, "另一条", 0.9, 0, null, null));
        List<RetrievedChunk> result = ChatRetrievalService.dedupForTopK(rows, Map.of(), 2);
        assertThat(result).extracting(RetrievedChunk::content)
                .containsExactly("重复内容", "另一条");
    }
}
