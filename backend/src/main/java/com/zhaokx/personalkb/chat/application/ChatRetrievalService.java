package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.common.config.RagProperties;
import com.zhaokx.personalkb.document.domain.Chunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RelevantChunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RetrievalQuery;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 8.3/16.11 检索编排：查询改写 → 时间解析（17.6.6）→ 向量化 → 多库向量检索（ANY 过滤）→
 * 相同内容去重（保留相似度最高的一个）→ 按相似度从高到低编号。
 * 候选数按 16.11：min(RAG_CANDIDATE_LIMIT × 库数, 50)，阈值与 topK 不随库数变。
 * “现在”由调用方在一次请求里取一次传入（17.3 末尾/17.6.1），时间解析、检索条件共用。
 * 检索 SQL 在只读事务内执行（SET LOCAL 生效）。
 */
@Service
public class ChatRetrievalService {

    /** 16.11：跨库候选数上限 50。 */
    static final int CANDIDATE_CAP = 50;

    private final QueryRewriteService queryRewrite;
    private final TimeParseService timeParse;
    private final EmbeddingGateway embeddingGateway;
    private final ChunkRepository chunkRepository;
    private final RagProperties ragProperties;

    public ChatRetrievalService(QueryRewriteService queryRewrite, TimeParseService timeParse,
            EmbeddingGateway embeddingGateway, ChunkRepository chunkRepository, RagProperties ragProperties) {
        this.queryRewrite = queryRewrite;
        this.timeParse = timeParse;
        this.embeddingGateway = embeddingGateway;
        this.chunkRepository = chunkRepository;
        this.ragProperties = ragProperties;
    }

    /** 检索结果：编号后的引用来源、实际用于检索的查询（排障日志用）、解析出的时间（sources 事件用）。 */
    public record RetrievalResult(List<RetrievedChunk> sources, String searchQuery,
            ChatSink.TimeFilter timeFilter, Instant now) {
    }

    @Transactional(readOnly = true)
    public RetrievalResult retrieve(List<UUID> categoryIds, String question,
            List<PromptAssembler.HistoryPair> history, Instant now) {
        String searchQuery = queryRewrite.rewrite(question, history);
        TimeParseService.Result time = timeParse.parse(question, history, now);
        com.zhaokx.personalkb.llm.EmbeddingBatch embedding =
                embeddingGateway.embed(List.of(searchQuery));
        double[] queryVector = embedding.vectors().getFirst();
        // 17.6.6 步骤 4：解析出时间点时把“现在”换成它（第二批未接线，本批补上）；
        // 只给日期的时间点另产当天 00:00:00 作为终止型时刻的比较基准（16.9 追加行）。
        Instant asOf = time.at() != null ? time.at() : now;
        Instant asOfDayStart = time.pointDayStart() != null ? time.pointDayStart() : asOf;
        List<RelevantChunk> rows = chunkRepository.searchRelevant(new RetrievalQuery(
                categoryIds, queryVector,
                candidateLimitFor(categoryIds.size(), ragProperties.candidateLimit()),
                ragProperties.minSimilarity(),
                ragProperties.memoMinSimilarity(),
                effectiveMemoMax(),
                asOf,
                asOfDayStart,
                time.recordedRangeFrom(), time.recordedRangeUntil(),
                ragProperties.topK(),
                time.validRangeFrom(), time.validRangeUntil(),
                time.isHistoryField(),
                embedding.model()));
        List<RetrievedChunk> ranked = attachFacts(rank(dedupByContent(rows)), asOf, time);
        return new RetrievalResult(ranked, searchQuery, time.toTimeFilter(), now);
    }

    /**
     * docs/05 §2.4/§2.5：命中备忘的可见事实按同一查询口径挂到引用上——记录/当前口径用
     * 时间点，业务历史口径用有效区间求交；补录过去的过事实在历史查询里同样可见。
     */
    private List<RetrievedChunk> attachFacts(List<RetrievedChunk> ranked, Instant asOf,
            TimeParseService.Result time) {
        List<UUID> memoDocumentIds = ranked.stream()
                .filter(chunk -> chunk.sourceType() == com.zhaokx.personalkb.document.domain.SourceType.MEMO)
                .map(RetrievedChunk::documentId)
                .distinct()
                .toList();
        if (memoDocumentIds.isEmpty()) {
            return ranked;
        }
        List<com.zhaokx.personalkb.document.domain.ContextFact> facts =
                time.validRangeFrom() != null || time.validRangeUntil() != null
                        ? chunkRepository.findFactsIntersecting(memoDocumentIds,
                                time.validRangeFrom(), time.validRangeUntil(), null)
                        : chunkRepository.findVisibleFacts(memoDocumentIds, asOf, null);
        java.util.Map<UUID, List<com.zhaokx.personalkb.document.domain.ContextFact>> byDocument =
                facts.stream().collect(java.util.stream.Collectors.groupingBy(
                        com.zhaokx.personalkb.document.domain.ContextFact::documentId));
        return ranked.stream()
                .map(chunk -> chunk.facts().isEmpty()
                        ? new RetrievedChunk(chunk.chunkId(), chunk.documentId(), chunk.documentTitle(),
                                chunk.categoryName(), chunk.chunkIndex(), chunk.headingPath(), chunk.content(),
                                chunk.rank(), chunk.similarity(), chunk.sourceType(), chunk.recordedAt(),
                                byDocument.getOrDefault(chunk.documentId(), List.of()))
                        : chunk)
                .toList();
    }

    /**
     * 17.11：备忘限额 0 = 不限；大于 RAG_TOP_K 时等同不限。两种情况都传 null 给 SQL。
     */
    public Integer effectiveMemoMax() {
        int max = ragProperties.memoMaxInContext();
        if (max <= 0 || max > ragProperties.topK()) {
            return null;
        }
        return max;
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
     * 17.6.5：去重前的内存排序按“相似度降序、记录时间降序、切片 id 升序”——
     * 与检索 SQL 的并列顺序一致，两边保留同一条。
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

    /** 17.6.5 去重排序：similarity 降序、recordedAt 降序（null 视为最旧）、chunkId 升序。 */
    private static Comparator<RelevantChunk> dedupOrder() {
        return Comparator.comparingDouble(RelevantChunk::similarity).reversed()
                .thenComparing(RelevantChunk::recordedAt,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(row -> row.chunk().id());
    }

    /** 按相似度从高到低编号，rank 从 1 开始（回答里的 [n] 对应 sources[n-1]）。 */
    public static List<RetrievedChunk> rank(List<RetrievedChunk> chunks) {
        List<RetrievedChunk> ranked = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            RetrievedChunk source = chunks.get(i);
            ranked.add(new RetrievedChunk(source.chunkId(), source.documentId(), source.documentTitle(),
                    source.categoryName(), source.chunkIndex(), source.headingPath(), source.content(),
                    i + 1, source.similarity(), source.sourceType(), source.recordedAt(), source.facts()));
        }
        return ranked;
    }

    private static RetrievedChunk toRetrievedChunk(RelevantChunk row) {
        Chunk chunk = row.chunk();
        return new RetrievedChunk(chunk.id(), chunk.documentId(), row.documentTitle(), row.categoryName(),
                chunk.chunkIndex(), chunk.headingPath(), chunk.content(), 0, (float) row.similarity(),
                row.sourceType(), row.recordedAt());
    }
}
