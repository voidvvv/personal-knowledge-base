package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 事实版本仓储（docs/05 §2.4）。实现放 infrastructure（JdbcClient），事务由 application 持有。
 * 已确认的单值属性由数据库排他约束 ex_memo_fact_single_value 兜底拒绝重叠。
 */
public interface MemoFactRepository {

    /** 按「知识库 + 对象 + 属性」串行化事实写入（事务级 advisory lock）。 */
    void lockScope(UUID categoryId, String subjectKey, String attributeKey);

    /**
     * docs/05 §2.11：拿到全部事务锁之后取一次数据库写入时刻，供同一操作的新事实与
     * 所有修订行共用。用 clock_timestamp() 而不是 now()（后者是事务开始时间）——
     * 等过类别锁之后，now() 会把记录时刻提前，造成“旧区间已关闭、新事实还没记录”的空窗。
     * 精度到 PostgreSQL timestamptz 的微秒；承诺的是应用写入时点，不是物理提交瞬间。
     */
    Instant currentDatabaseTime();

    void insert(MemoFact fact);

    Optional<MemoFact> findById(UUID id);

    /** 一条备忘的全部事实，按业务生效时间倒序。 */
    List<MemoFact> findByDocument(UUID documentId);

    /**
     * docs/05 §2.4 评审批次：一条备忘在 asOfValid 有效、且在 asOfRecorded 时刻已认可的事实。
     * 区间与状态按 kb_memo_fact_revision 回放到“当时”，不再直接拿当前（可能已被关闭/撤销）的值。
     */
    List<MemoFact> findEffectiveByDocument(UUID documentId, Instant asOfValid, Instant asOfRecorded);

    /**
     * 检索用：给定文档集合在某个时刻的可见事实。
     * 条件：CONFIRMED、valid_from <= asOfValid、valid_until 为空或 > asOfValid、
     * recorded_at <= asOfRecorded（asOfRecorded 为空时用 asOfValid）。
     */
    List<MemoFact> findVisibleByDocumentIds(List<UUID> documentIds, Instant asOfValid, Instant asOfRecorded);

    /**
     * 历史/当前查询：某对象某属性在 asOfValid 生效、且在 asOfRecorded 之前已记录的事实。
     * 没有命中返回 empty，由调用方返回「缺少当前值」，不悄悄回退旧值。
     */
    Optional<MemoFact> findCurrent(UUID categoryId, String subjectKey, String attributeKey,
            Instant asOfValid, Instant asOfRecorded);

    /** 历史区间求交：业务有效区间与 [from, until) 有交集的事实（含已撤销，按需要由调用方筛）。 */
    List<MemoFact> findHistory(UUID categoryId, String subjectKey, String attributeKey,
            Instant from, Instant until, Instant asOfRecorded);

    /** 已确认事实里与 [from, until) 重叠的那一条（用于拒绝不可关闭的重叠）。 */
    Optional<MemoFact> findConfirmedOverlapping(UUID categoryId, String subjectKey, String attributeKey,
            Instant from, Instant until);

    /** 已确认且开始时间早于 at 的开放区间（用于按业务生效时间关闭旧区间）。 */
    Optional<MemoFact> findOpenConfirmedBefore(UUID categoryId, String subjectKey, String attributeKey,
            Instant at);

    /** 关闭旧区间：valid_until = newValidUntil，superseded_by = newFactId；recordedAt 为本次操作时刻。 */
    void close(UUID factId, Instant newValidUntil, UUID newFactId, Instant recordedAt);

    /** 确认候选：status=CONFIRMED；recordedAt 为本次操作时刻（不覆盖候选自己的创建时刻）。 */
    void confirm(UUID factId, Instant recordedAt);

    /** 显式撤销：状态置 RETRACTED；有效期至为空或晚于 at 时收到 at；recordedAt 为本次操作时刻。 */
    void retract(UUID factId, Instant at, Instant recordedAt);

    /** 候选原地更新（确认后的事实不走这里）。 */
    void updateCandidate(UUID factId, MemoFactValueType valueType, String valueText,
            Instant validFrom, Instant validUntil, int evidenceStart, Integer evidenceEnd, String evidenceText);
}
