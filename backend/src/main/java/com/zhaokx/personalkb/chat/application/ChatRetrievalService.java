package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.common.config.RagProperties;
import com.zhaokx.personalkb.document.domain.Chunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RelevantChunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RetrievalQuery;
import com.zhaokx.personalkb.document.domain.ContextFact;
import com.zhaokx.personalkb.document.domain.SourceType;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import com.zhaokx.personalkb.wiki.WikiChatSearch;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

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
    private static final Logger log = LoggerFactory.getLogger(ChatRetrievalService.class);

    private final QueryRewriteService queryRewrite;
    private final TimeParseService timeParse;
    private final EmbeddingGateway embeddingGateway;
    private final RetrievalReadService retrievalReadService;
    private final RagProperties ragProperties;
    private WikiChatSearch wikiSearch;

    @Autowired
    void setWikiSearch(WikiChatSearch wikiSearch) {
        this.wikiSearch = wikiSearch;
    }

    public ChatRetrievalService(QueryRewriteService queryRewrite, TimeParseService timeParse,
            EmbeddingGateway embeddingGateway, RetrievalReadService retrievalReadService,
            RagProperties ragProperties) {
        this.queryRewrite = queryRewrite;
        this.timeParse = timeParse;
        this.embeddingGateway = embeddingGateway;
        this.retrievalReadService = retrievalReadService;
        this.ragProperties = ragProperties;
    }

    /** 检索结果：编号后的引用来源、实际用于检索的查询（排障日志用）、解析出的时间（sources 事件用）。 */
    public record RetrievalResult(List<RetrievedChunk> sources, String searchQuery,
            ChatSink.TimeFilter timeFilter, Instant now) {
    }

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
        RetrievalQuery query = new RetrievalQuery(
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
                embedding.model(),
                time.occurredRangeFrom(), time.occurredRangeUntil());
        // docs/05 §2.12：向量化在快照之前完成；切片与事实在同一 REPEATABLE READ 只读事务里读，
        // 发布不会卡在两条 SQL 之间造成“旧切片 + 新事实证据”。
        RetrievalReadService.ReadResult read = retrievalReadService.read(query, asOf, time);
        List<RelevantChunk> rows = read.rows();
        // docs/05 §3/§8：先把可见事实挂到候选上，再按「内容 + 事实/版本/区间」去重、消耗备忘配额，
        // 最后才取 topK；事件口径不把业务有效区间当事件时间用，也不拿事实的 valid 区间混筛。
        Map<UUID, List<ContextFact>> factsByDocument = read.factsByDocument();
        boolean hasDocuments = !rows.isEmpty() && rows.getFirst().hasDocuments();
        List<RetrievedChunk> ranked = rank(dedupForTopK(rows, factsByDocument, ragProperties.topK(),
                effectiveMemoMax(), hasDocuments));
        if (wikiSearch != null && "NONE".equals(time.status()) && wikiSearch.supports(question)) {
            ranked = withWikiEvidence(categoryIds, question, searchQuery, embedding, ranked);
        }
        return new RetrievalResult(ranked, searchQuery, time.toTimeFilter(), now);
    }

    private List<RetrievedChunk> withWikiEvidence(List<UUID> categories, String original, String rewritten,
            com.zhaokx.personalkb.llm.EmbeddingBatch embedding, List<RetrievedChunk> ranked) {
        try {
            return rank(wikiSearch.rerank(categories, original, rewritten, embedding.vectors().getFirst(), embedding.model(),
                    ranked, ragProperties.topK()));
        } catch (org.springframework.dao.DataAccessException ex) {
            log.warn("Wiki 召回暂不可用，本次使用文档检索");
            return ranked;
        }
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

    /**
     * docs/05 §3：去重与最终 topK 的顺序——先按 17.6.5 顺序去重，再截到 topK。
     * 去重身份不是裸内容：备忘还要带文档版本、业务有效区间与可见事实 id，
     * 同一段文案代表不同事实/版本/区间时不会被抹掉；普通文档仍按内容去重。
     */
    public static List<RetrievedChunk> dedupForTopK(List<RelevantChunk> rows,
            Map<UUID, List<ContextFact>> factsByDocument, int topK) {
        return dedupForTopK(rows, factsByDocument, topK, null, false);
    }

    /**
     * docs/05 §3/§8：去重与最终 topK 的顺序——先按 17.6.5 顺序去重，再消耗备忘配额，最后截 topK。
     * 去重身份不是裸内容：备忘还要带文档版本、业务有效区间、事件时间与可见事实 id；
     * 同一段文案代表不同事实/版本/区间时不会被抹掉。配额在去重后才计数，重复条目不再占名额。
     */
    public static List<RetrievedChunk> dedupForTopK(List<RelevantChunk> rows,
            Map<UUID, List<ContextFact>> factsByDocument, int topK, Integer memoMax,
            boolean hasDocuments) {
        if (topK <= 0) {
            return List.of();
        }
        boolean quotaEnabled = hasDocuments && memoMax != null && memoMax > 0;
        List<RelevantChunk> sorted = new ArrayList<>(rows);
        sorted.sort(dedupOrder());
        Set<String> seen = new HashSet<>();
        List<RetrievedChunk> result = new ArrayList<>();
        int memos = 0;
        for (RelevantChunk row : sorted) {
            List<ContextFact> facts = factsByDocument.getOrDefault(row.chunk().documentId(), List.of());
            if (!seen.add(dedupIdentity(row, facts))) {
                continue;
            }
            if (quotaEnabled && row.sourceType() == SourceType.MEMO) {
                if (memos >= memoMax) {
                    continue;
                }
                memos++;
            }
            result.add(toRetrievedChunk(row, facts));
            if (result.size() >= topK) {
                break;
            }
        }
        return result;
    }

    /** 去重身份：内容 + 备忘的版本/有效区间/事件时间/事实 id；普通文档只用内容（17.6.5 原口径）。 */
    public static String dedupIdentity(RelevantChunk row, List<ContextFact> facts) {
        StringBuilder key = new StringBuilder(row.chunk().content());
        if (row.sourceType() == SourceType.MEMO) {
            key.append("|v").append(row.documentVersion())
                    .append("|f").append(row.memoValidFrom())
                    .append("|u").append(row.memoValidUntil())
                    .append("|o").append(row.memoOccurredAt());
            facts.stream().map(ContextFact::factId).sorted()
                    .forEach(factId -> key.append("|fact:").append(factId));
        }
        return key.toString();
    }

    /** 按相似度从高到低编号，rank 从 1 开始（回答里的 [n] 对应 sources[n-1]）。 */
    public static List<RetrievedChunk> rank(List<RetrievedChunk> chunks) {
        List<RetrievedChunk> ranked = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            RetrievedChunk source = chunks.get(i);
            ranked.add(new RetrievedChunk(source.chunkId(), source.documentId(), source.documentTitle(),
                    source.categoryName(), source.chunkIndex(), source.headingPath(), source.content(),
                    i + 1, source.similarity(), source.sourceType(), source.recordedAt(), source.facts(),
                    source.occurredAt()));
        }
        return ranked;
    }

    private static RetrievedChunk toRetrievedChunk(RelevantChunk row) {
        Chunk chunk = row.chunk();
        return new RetrievedChunk(chunk.id(), chunk.documentId(), row.documentTitle(), row.categoryName(),
                chunk.chunkIndex(), chunk.headingPath(), chunk.content(), 0, (float) row.similarity(),
                row.sourceType(), row.recordedAt());
    }

    private static RetrievedChunk toRetrievedChunk(RelevantChunk row, List<ContextFact> facts) {
        Chunk chunk = row.chunk();
        return new RetrievedChunk(chunk.id(), chunk.documentId(), row.documentTitle(), row.categoryName(),
                chunk.chunkIndex(), chunk.headingPath(), chunk.content(), 0, (float) row.similarity(),
                row.sourceType(), row.recordedAt(), facts, row.memoOccurredAt());
    }
}
