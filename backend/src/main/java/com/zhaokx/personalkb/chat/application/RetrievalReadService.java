package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.document.domain.ChunkRepository;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RelevantChunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RetrievalQuery;
import com.zhaokx.personalkb.document.domain.ContextFact;
import com.zhaokx.personalkb.document.domain.SourceType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * docs/05 §2.12：切片与事实必须读同一个数据库快照。
 *
 * <p>发布可能在“切片 SQL”和“事实 SQL”之间提交；如果两条读各拿一个 READ COMMITTED 快照，
 * 事实查询会按新的 published_version 取证据，却挂到前一条 SQL 返回的旧切片上。
 * 这里把两条读放进同一个 REPEATABLE READ 只读事务（快照在第一条查询时建立），
 * 保证切片、文档发布代号与事实证据同一版本。
 *
 * <p>远程模型调用（查询改写/向量化）在调用本服务之前完成，不在快照阶段内。
 */
@Service
public class RetrievalReadService {

    private final ChunkRepository chunkRepository;

    public RetrievalReadService(ChunkRepository chunkRepository) {
        this.chunkRepository = chunkRepository;
    }

    public record ReadResult(List<RelevantChunk> rows, Map<UUID, List<ContextFact>> factsByDocument) {
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReadResult read(RetrievalQuery query, Instant asOf, TimeParseService.Result time) {
        List<RelevantChunk> rows = chunkRepository.searchRelevant(query);
        Map<UUID, List<ContextFact>> factsByDocument = time.isEventField()
                ? Map.of()
                : loadFacts(rows, asOf, time);
        return new ReadResult(rows, factsByDocument);
    }

    /** 命中备忘的可见事实按同一查询口径取：记录/当前口径用时间点，历史口径用有效区间求交。 */
    private Map<UUID, List<ContextFact>> loadFacts(List<RelevantChunk> rows, Instant asOf,
            TimeParseService.Result time) {
        List<UUID> memoDocumentIds = rows.stream()
                .filter(row -> row.sourceType() == SourceType.MEMO)
                .map(row -> row.chunk().documentId())
                .distinct()
                .toList();
        if (memoDocumentIds.isEmpty()) {
            return Map.of();
        }
        List<ContextFact> facts = time.validRangeFrom() != null || time.validRangeUntil() != null
                ? chunkRepository.findFactsIntersecting(memoDocumentIds,
                        time.validRangeFrom(), time.validRangeUntil(), null)
                : chunkRepository.findVisibleFacts(memoDocumentIds, asOf, null);
        return facts.stream().collect(Collectors.groupingBy(ContextFact::documentId));
    }
}
