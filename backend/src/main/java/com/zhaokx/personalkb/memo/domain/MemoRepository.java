package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 备忘仓储。实现放 infrastructure（JdbcClient），事务由 application 层持有（12.2）。
 * 涉及 kb_document / kb_category 的备忘专属 SQL 放在这里（memo 依赖 document，
 * SQL 级联表不引入模块依赖，做法同 document 模块的 findCategoryNames）。
 */
public interface MemoRepository {

    void insert(Memo memo);

    Optional<Memo> findByDocumentId(UUID documentId);

    Optional<MemoView> findViewByDocumentId(UUID documentId);

    List<MemoView> findByFilters(MemoQuery query, Instant asOf, MemoSort sort, int offset, int limit);

    long countByFilters(MemoQuery query, Instant asOf);

    /**
     * 17.5.2 修改的第一件事：条件更新文档行——置回待处理、清错误信息、重算标题、
     * 尝试次数清零、入库代号加一、版本号加一。条件：编号对、来源是备忘、版本号等于入参。
     * 返回 false 表示版本号已变（409 MEMO_VERSION_CONFLICT）。
     */
    boolean updateDocumentRowForMemoEdit(UUID id, String newTitle, int expectedVersion);

    /** 17.5.2 修改的第三件事：写入新正文（备忘行的正文、类别、有效期、事件时间，刷新 updated_at）。 */
    void updateBody(UUID id, String content, MemoKind kind, Instant validFrom, Instant validUntil,
            Instant occurredAt);

    /** 17.4.2 删除的第一件事：把别的备忘指向这一条的取代关系清掉（两列一起）。返回清掉的行数。 */
    int clearSupersededPointingTo(UUID deletedMemoId);

    /** 17.4.2 删除的第二件事：删文档行（MEMO 条件），备忘行、切片、解析文本随外键级联删除。 */
    boolean deleteMemoDocument(UUID id);

    /** 17.4.2 设或清除有效期：只动备忘行的两列，不动版本号，不触发重新向量化。 */
    void updateValidity(UUID id, Instant validFrom, Instant validUntil);

    /**
     * 17.4.2 取代：写被取代关系与确认时刻。条件写入（superseded_by IS NULL），
     * 返回 false 表示已被别的备忘取代（409 MEMO_SUPERSEDE_CONFLICT）。
     */
    boolean markSuperseded(UUID id, UUID byMemoId, Instant supersededAt);

    /** 17.4.2 撤销取代：两列一起清掉。没有取代关系时照样成功。 */
    void clearSupersede(UUID id);

    /** 17.2.3 预置"备忘"知识库：固定编号的行是否存在。 */
    boolean presetCategoryExists(UUID presetCategoryId);

    /**
     * docs/05 §2.2：按更替范围序列化。拿事务级 advisory lock（按知识库编号），
     * 取代、修改、归档、恢复、清除正文与事实写入都先拿它，再复查状态。
     */
    void lockScope(UUID categoryId);

    /** docs/05 §2.2：沿 superseded_by 链上溯，判断 startId 的链里是否有 needle（传递成环检查）。 */
    boolean supersedeChainContains(UUID startId, UUID needle);

    /** docs/05 §2.1：归档（软删除）。不删行、不动取代关系，旧备忘保持失效。 */
    void archive(UUID id);

    /** docs/05 §2.1：显式恢复归档。 */
    void restore(UUID id);

    /**
     * docs/05 §2.1：显式清除正文（隐私动作）。清空备忘正文、解析文本、切片与引用快照正文，
     * 保留归档墓碑行与取代链。切片由调用方在同一事务里先通过切片仓储删除。
     */
    void markPurged(UUID id, String tombstoneTitle);

    /** docs/05 §2.3：纠错前保存原文快照。 */
    void insertRevision(MemoRevision revision);

    /** docs/05 §2.3：按版本倒序列出修订快照。 */
    List<MemoRevision> findRevisions(UUID documentId);

    /**
     * 17.2.3 重建预置库：按固定编号插入。名称被占用（唯一约束）时返回 false，
     * 由调用方记警告、应用照常启动。
     */
    boolean rebuildPresetCategory(UUID presetCategoryId, String name, String description);

    /** 备忘响应带知识库名称（SQL 级联表，不引入对 category 模块的依赖）。 */
    Map<UUID, String> findCategoryNames(Set<UUID> categoryIds);
}
