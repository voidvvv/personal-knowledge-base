package com.zhaokx.personalkb.memo.domain;

import com.zhaokx.personalkb.document.domain.DocumentStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 17.8 写入时整理建议的持久层：organize 三列的读写、采纳类别、候选检索与目标正文预览。
 * 事务边界在 application 层（12.2）；这里只做条件 SQL，不判断业务语义。
 */
public interface MemoOrganizeRepository {

    /**
     * 17.8.1/17.8.3 触发：把 READY 的备忘置为 PENDING。条件里的 version 来自 READY 那一刻，
     * 编辑会递增 version，旧版本的任务因此落不上（17.8.1「上一次的建议作废」）。
     * 返回 false 表示不是 READY、版本已变或已经是 PENDING（重复触发不重复入队）。
     */
    boolean markPending(UUID documentId, int expectedVersion, Instant updatedAt);

    /** READY 事件重投守卫：该版本此刻是否已经是 PENDING（崩溃后重投、同版本重复事件）。 */
    boolean isPendingForVersion(UUID documentId, int expectedVersion);

    /**
     * 启动恢复：同一时刻只让一个实例扫描（事务级 advisory lock，复用现有重试/锁机制）。
     * 调用方必须包在事务里，锁随事务结束释放。
     */
    boolean tryLockRecovery();

    /**
     * 启动恢复扫描：持久 PENDING 的备忘行，带当前 document version/ingest_revision 与
     * 是否已有用户处理过的建议项。调用方按行决定重投或收尾到终态。
     */
    List<PendingRecovery> findPendingForRecovery(int limit);

    /** 启动恢复：持久 PENDING 但不是 READY（入库失败/长期未完成）时收尾为 FAILED，清空建议。 */
    boolean failPending(UUID documentId, int expectedVersion, Instant updatedAt);

    /** 启动恢复：已有 ADOPTED/IGNORED 项时保留用户决定，只把状态收尾为 SUCCEEDED。 */
    boolean settlePendingKeepingSuggestions(UUID documentId, int expectedVersion, Instant updatedAt);

    /**
     * 17.8.3 落结果：只有当前版本仍是 READY 且状态还是 PENDING 时才写。
     * 旧任务晚到、编辑/重新发布、删除、重复任务都不会覆盖当前版本。
     */
    boolean saveResult(UUID documentId, int expectedVersion, MemoOrganizeStatus status,
            String suggestionsJson, Instant updatedAt);

    /** 17.8.1 修改：旧建议作废，清空数组、状态回 NONE、时间清空。 */
    void clear(UUID documentId);

    /** 17.8.4 采纳/忽略：只替换建议数组（各项 state），不改备忘本身的类别/有效期/取代。 */
    void updateSuggestions(UUID documentId, String suggestionsJson, Instant updatedAt);

    /** 17.8.4 采纳类别：只写 kind，不递增版本、不重新向量化、不影响检索。 */
    void updateKind(UUID documentId, MemoKind kind);

    /** 17.8.2 以这条备忘送去向量化的那段文字的向量作查询（取已发布代号的第一个切片）。 */
    Optional<double[]> findRepresentativeVector(UUID documentId);

    /**
     * 17.8.2 候选：同库、只 MEMO、当前有效、排除自己、不限制记录时间方向，
     * 同事实身份优先、其余按相似度；不足 N 条给几条。
     */
    List<MemoCandidate> findCandidates(UUID categoryId, UUID selfDocumentId, double[] queryVector,
            double minSimilarity, int limit, Instant asOf);

    /** 17.8.3 取代建议的目标正文（响应装配时按当下数据刷新前 30 字，目标删除时为空）。 */
    Map<UUID, String> findContents(Set<UUID> documentIds);

    /**
     * 启动恢复的一行：document 当时的最新 version/ingest_revision、文档状态，
     * 以及建议数组里是否已有 ADOPTED/IGNORED（有则不能再用新建议覆盖用户决定）。
     */
    record PendingRecovery(UUID documentId, int version, int ingestRevision,
            DocumentStatus documentStatus, boolean hasHandledSuggestion) {
    }
}
