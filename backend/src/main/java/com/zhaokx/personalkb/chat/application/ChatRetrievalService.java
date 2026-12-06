package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.common.config.RagProperties;
import com.zhaokx.personalkb.document.domain.Chunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RelevantChunk;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 8.3/16.11 检索编排：查询改写 → 向量化 → 多库向量检索（ANY 过滤）→ 相同内容去重
 * （保留相似度最高的一个）→ 按相似度从高到低编号。
 * 候选数按 16.11：min(RAG_CANDIDATE_LIMIT × 库数, 50)，阈值与 topK 不随库数变。
 * 检索 SQL 在只读事务内执行（SET LOCAL 生效）。
 */
@Service
public class ChatRetrievalService {

    /** 16.11：跨库候选数上限 50。 */
    static final int CANDIDATE_CAP = 50;

    private final QueryRewriteService queryRewrite;
    private final EmbeddingGateway embeddingGateway;
    private final ChunkRepository chunkRepository;
    private final RagProperties ragProperties;

    public ChatRetrievalService(QueryRewriteService queryRewrite, EmbeddingGateway embeddingGateway,
            ChunkRepository chunkRepository, RagProperties ragProperties) {
        this.queryRewrite = queryRewrite;
        this.embeddingGateway = embeddingGateway;
        this.chunkRepository = chunkRepository;
        this.ragProperties = ragProperties;
    }

    /** 检索结果：编号后的引用来源与实际用于检索的查询（排障日志用）。 */
    public record RetrievalResult(List<RetrievedChunk> sources, String searchQuery) {
    }

    @Transactional(readOnly = true)
    public RetrievalResult retrieve(List<UUID> categoryIds, String question,
            List<PromptAssembler.HistoryPair> history) {
        String searchQuery = queryRewrite.rewrite(question, history);
        double[] queryVector = embeddingGateway.embed(List.of(searchQuery)).vectors().getFirst();
        List<RelevantChunk> rows = chunkRepository.searchRelevant(categoryIds, queryVector,
                candidateLimitFor(categoryIds.size(), ragProperties.candidateLimit()),
                ragProperties.minSimilarity(), ragProperties.topK());
        return new RetrievalResult(rank(dedupByContent(rows)), searchQuery);
    }

    /**
     * 16.11 候选放大公式：min(RAG_CANDIDATE_LIMIT × 库数, 50)。
     * 公式照 16.9/16.11 字面实现：封顶对任意库数生效，配置 >50 时单库候选数也封到 50
     * （默认 10 时单库与 v1 一致）；阈值与 topK 不随库数变。
     */
    public static int candidateLimitFor(int categoryCount, int configuredLimit) {
        if (categoryCount < 1) {
            throw new IllegalArgumentException("知识库数量至少为 1");
        }
        return Math.min(configuredLimit * categoryCount, CANDIDATE_CAP);
    }

    /**
     * 8.3 检索第 3 步：内容完全相同的切片只保留相似度最高的一个
     * （同名文件重复上传会产生内容相同的切片）。输入按相似度降序；
     * 16.9：相似度并列时按 chunk id 升序，保证确定性。
     */
    public static List<RetrievedChunk> dedupByContent(List<RelevantChunk> rows) {
        List<RelevantChunk> sorted = new ArrayList<>(rows);
        sorted.sort(dedupOrder());
        Set<String> seen = new HashSet<>();
        List<RetrievedChunk> result = new ArrayList<>();
        for (RelevantChunk row : sorted) {
            if (seen.add(row.chunk().content())) {
                result.add(toRetrievedChunk(row));
            }
        }
        return result;
    }

    /** 16.9 去重排序：similarity 降序，并列时 chunkId 升序。 */
    private static Comparator<RelevantChunk> dedupOrder() {
        return Comparator.comparingDouble(RelevantChunk::similarity).reversed()
                .thenComparing(row -> row.chunk().id());
    }

    /** 按相似度从高到低编号，rank 从 1 开始（回答里的 [n] 对应 sources[n-1]）。 */
    public static List<RetrievedChunk> rank(List<RetrievedChunk> chunks) {
        List<RetrievedChunk> ranked = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            RetrievedChunk source = chunks.get(i);
            ranked.add(new RetrievedChunk(source.chunkId(), source.documentId(), source.documentTitle(),
                    source.categoryName(), source.chunkIndex(), source.headingPath(), source.content(),
                    i + 1, source.similarity()));
        }
        return ranked;
    }

    private static RetrievedChunk toRetrievedChunk(RelevantChunk row) {
        Chunk chunk = row.chunk();
        return new RetrievedChunk(chunk.id(), chunk.documentId(), row.documentTitle(), row.categoryName(),
                chunk.chunkIndex(), chunk.headingPath(), chunk.content(), 0, (float) row.similarity());
    }
}
