package com.zhaokx.personalkb.document.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 文档仓储。实现放 infrastructure（JdbcClient），事务由 application 层持有（12.2）。
 */
public interface DocumentRepository {

    java.util.Map<UUID, Long> wikiPageCounts(UUID categoryId, List<UUID> ids);

    record CopyReceipt(String fingerprint, UUID documentId) {}

    List<Document> uploadMatches(UUID categoryId, String name, String digest);

    Optional<CopyReceipt> copyReceipt(UUID categoryId, UUID requestId);

    void recordCopy(UUID categoryId, UUID requestId, String fingerprint, UUID documentId);

    void insert(Document document);

    Optional<Document> findById(UUID id);

    /** 是否存在该知识库（SQL 级校验，不引入对 category 模块的依赖）。 */
    boolean categoryExists(UUID categoryId);

    long countByFilters(DocumentQuery query);

    List<Document> findByFilters(DocumentQuery query, DocumentSort sort, int offset, int limit);

    List<Document> findByIds(List<UUID> ids);

    /**
     * 6.5 原子认领：PENDING → PROCESSING 且 attempts+1；认领失败返回 empty。
     * 17.5.3：认领时记下 attempts 与入库代号（ingest_revision），写前核对用。
     */
    Optional<Claim> claimPending(UUID id);

    /** 认领结果：认领那一刻的尝试次数与入库代号（17.5.3）。 */
    record Claim(UUID documentId, int attempts, int ingestRevision) {
    }

    /**
     * 8.1 失败落库：写错误码/消息，置 FAILED。条件写入（A1 + 17.5.3）：仅当文档仍处于
     * 本处理者认领的状态（PROCESSING、attempts 与入库代号都匹配认领时的值）才生效，
     * 返回是否写入；为 false 表示处理权已丢失（被巡检重置、被他人认领、或认领后被修改
     * 重新入队），调用方丢弃本次结果，不报错。
     */
    boolean markFailed(UUID id, int expectedAttempts, int expectedRevision,
            String errorCode, String errorMessage);

    /** 处理者兜底失败（processSafely）：仅当文档处于 PROCESSING 时置 FAILED（尽力而为的状态守卫）。 */
    boolean markFailedIfProcessing(UUID id, String errorCode, String errorMessage);

    /** 重置为 PENDING（手动重试或巡检），清空错误信息并刷新 updated_at。 */
    void resetToPending(UUID id);

    /** 处理结束后复核：文档是否 PENDING 且 ingest_revision 已大于本次认领代号（可证的新代）。 */
    boolean isPendingWithRevisionNewerThan(UUID id, int comparedRevision);

    /**
     * 8.1 原子写入的最后一步：置 READY。条件写入（A1 + 17.5.3）：仅当文档仍处于本处理者
     * 认领的状态（PROCESSING、attempts 与入库代号都匹配认领时的值）才生效，返回是否写入。
     */
    boolean markReady(UUID id, int expectedAttempts, int expectedRevision, long charCount, long chunkCount,
            String embeddingModel, int embeddingDimensions);

    /**
     * A1 处理心跳：仅当文档仍处于认领状态（PROCESSING、attempts 与入库代号都匹配，
     * 17.5.3 三项核对）时刷新 updated_at，返回是否仍持有处理权
     * （false = 已被巡检重置、被他人认领、或认领后被修改重新入队，处理应中止）。
     * 巡检的 10 分钟阈值因此限定为"真无进展"。
     */
    boolean refreshProcessingHeartbeat(UUID id, int expectedAttempts, int expectedRevision);

    /** 在当前事务内锁住知识库，协调创建、备忘变更和删库。 */
    void lockCategory(UUID categoryId);

    /** 在当前事务内清理 MEMO 内容和引用，并保留删除标记。 */
    boolean deleteMemoDocument(UUID id);

    /** 删除状态非 PROCESSING 的文档，返回是否删除成功（7.5：处理中不可删除）。 */
    boolean deleteIfNotProcessing(UUID id);

    /** 6.5 巡检：超过 staleMinutes 没有状态变化的 PROCESSING 重置为 PENDING，返回重置数量。 */
    int resetStaleProcessing(int staleMinutes);

    /**
     * 启动恢复（单实例契约）：重启后没有本进程的在途任务，把所有遗留 PROCESSING 重置为 PENDING，
     * 交给启动巡检重新入队；避免崩溃后要等 10 分钟 stale 阈值。
     */
    int resetProcessingForRestart();

    /** 6.5 巡检：取最早的待处理文档 id（最多 limit 个）。 */
    List<UUID> findPendingIds(int limit);

    /** 8.1 自动重试：因瞬时错误失败且 attempts 未达上限的 FAILED 重置为 PENDING。 */
    int resetFailedForAutoRetry(List<String> transientErrorCodes, int maxAttempts);

    /** 同一事务内按编号顺序锁住库内文档行，返回引用（含原始文件键，可为 null）。 */
    List<CategoryDocumentKey> findCategoryDocumentKeys(UUID categoryId);

    /** 批量取知识库名称（7.5 文档响应带 categoryName；SQL 级联表，不依赖 category 模块）。 */
    java.util.Map<UUID, String> findCategoryNames(java.util.Set<UUID> categoryIds);

    /** M3 网页去重：按（知识库, 规范化 source_url）找已有 WEB 文档（uk_document_web_url）。 */
    Optional<Document> findWebByCategoryAndUrl(UUID categoryId, String sourceUrl);

    /** M3 同 URL 内容变化：更新网页文档并重置为待处理（清错误、attempts 归零、入库代号+1，17.5.3）。 */
    void updateWebContentForReprocess(UUID id, String title, String finalUrl, long fileSize, String contentSha256);

    /** M3 页面无正文（8.2）：把网页文档置为 FAILED(WEB_PAGE_NO_TEXT)，失败原因可读。 */
    void markWebPageNoText(UUID id, String errorCode, String errorMessage);

    /**
     * 17.9.1 第 5 步：图片文字变化后重新向量化，但<b>不动版本号</b>（17.4.1）。
     * 条件更新：置回待处理、清错误、尝试次数清零、入库代号加一（17.5.3），
     * 旧切片继续服务到新代号发布；返回 false 表示不是备忘或已删除。
     */
    boolean prepareMemoReindex(UUID id);

    /** 孤儿文件清扫的文档侧引用集合（UPLOAD/WEB 的 storage_key）。 */
    List<String> findAllStorageKeys();
}
