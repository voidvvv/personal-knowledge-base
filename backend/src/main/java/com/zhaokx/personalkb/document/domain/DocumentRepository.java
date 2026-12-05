package com.zhaokx.personalkb.document.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 文档仓储。实现放 infrastructure（JdbcClient），事务由 application 层持有（12.2）。
 */
public interface DocumentRepository {

    void insert(Document document);

    Optional<Document> findById(UUID id);

    /** 是否存在该知识库（SQL 级校验，不引入对 category 模块的依赖）。 */
    boolean categoryExists(UUID categoryId);

    long countByFilters(DocumentQuery query);

    List<Document> findByFilters(DocumentQuery query, DocumentSort sort, int offset, int limit);

    List<Document> findByIds(List<UUID> ids);

    /** 6.5 原子认领：PENDING → PROCESSING 且 attempts+1；返回是否认领成功。 */
    boolean claimPending(UUID id);

    /** 8.1 失败落库：写错误码/消息，置 FAILED。 */
    void markFailed(UUID id, String errorCode, String errorMessage);

    /** 重置为 PENDING（手动重试或巡检），清空错误信息并刷新 updated_at。 */
    void resetToPending(UUID id);

    /** 8.1 原子写入：一个事务里删旧切片、写新切片、置 READY（切片操作在 ChunkRepository）。 */
    void markReady(UUID id, long charCount, long chunkCount, String embeddingModel, int embeddingDimensions);

    void deleteById(UUID id);

    /** 删除状态非 PROCESSING 的文档，返回是否删除成功（7.5：处理中不可删除）。 */
    boolean deleteIfNotProcessing(UUID id);

    /** 6.5 巡检：超过 staleMinutes 没有状态变化的 PROCESSING 重置为 PENDING，返回重置数量。 */
    int resetStaleProcessing(int staleMinutes);

    /** 6.5 巡检：取最早的待处理文档 id（最多 limit 个）。 */
    List<UUID> findPendingIds(int limit);

    /** 8.1 自动重试：因瞬时错误失败且 attempts 未达上限的 FAILED 重置为 PENDING。 */
    int resetFailedForAutoRetry(List<String> transientErrorCodes, int maxAttempts);

    /** 7.4 force 删除知识库时取待清理的原始文件键。 */
    List<String> findStorageKeysByCategory(UUID categoryId);

    /** 批量取知识库名称（7.5 文档响应带 categoryName；SQL 级联表，不依赖 category 模块）。 */
    java.util.Map<UUID, String> findCategoryNames(java.util.Set<UUID> categoryIds);
}
