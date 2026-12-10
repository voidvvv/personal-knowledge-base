package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.document.application.IngestionWorker;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.document.domain.SourceType;
import com.zhaokx.personalkb.memo.domain.Memo;
import com.zhaokx.personalkb.memo.domain.MemoChangeType;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoRevision;
import com.zhaokx.personalkb.memo.domain.MemoView;
import com.zhaokx.personalkb.memo.infrastructure.persistence.JdbcClientMemoRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 17.4 / 17.5 备忘的写侧：保存、修改、删除（归档）、恢复、清除正文、有效期、标失效、取代与撤销取代。
 * 事务边界在本层（12.2）。保存与修改在事务提交以后交给后台入库（17.5.1），
 * 入队失败不影响响应，文档行停在待处理，巡检会重新入队。
 *
 * <p>docs/05 §2.1–§2.3：删除改成归档（旧备忘保持失效、不自动恢复）；清除正文是显式隐私动作；
 * 编辑先留修订快照；取代在范围锁内复查目标状态并拒绝传递成环。
 */
@Service
public class MemoService {

    private static final Logger log = LoggerFactory.getLogger(MemoService.class);
    private static final String PURGED_TITLE = "已清除的备忘";

    private final MemoRepository memoRepository;
    private final DocumentRepository documentRepository;
    private final ChunkRepository chunkRepository;
    private final MemoContentValidator contentValidator;
    private final IngestionWorker worker;

    public MemoService(MemoRepository memoRepository, DocumentRepository documentRepository,
            ChunkRepository chunkRepository, MemoProperties memoProperties, IngestionWorker worker) {
        this.memoRepository = memoRepository;
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.contentValidator = new MemoContentValidator(memoProperties);
        this.worker = worker;
    }

    /**
     * 17.4.1 保存：一个事务里先写文档行（来源 MEMO，状态待处理）再写备忘行；
     * 返回的备忘对象在事务内装配——入队发生在提交以后，事务内读到的必然是待处理
     * （2026-12-10 评审批次：消灭「提交后事务外二次查询时异步入库已置为处理中」的竞态窗口）。不带知识库时进预置的"备忘"知识库，预置库不在且建不回来时 404。
     */
    @Transactional
    public MemoView create(String rawContent, UUID categoryIdParam, MemoKind kind,
            Instant validFrom, Instant validUntil, Instant occurredAt) {
        String content = contentValidator.requireValidContent(rawContent);
        UUID categoryId = requireCategoryId(categoryIdParam);
        MemoContentValidator.requireValidFromBeforeValidUntil(validFrom, validUntil);
        UUID id = UUID.randomUUID();
        documentRepository.insert(new Document(id, categoryId, SourceType.MEMO, MemoTitle.of(content),
                DocumentStatus.PENDING, null, null, null, null, null, null, null, null, null, null,
                0, 0, null, null, 0, 0, null, null, null));
        memoRepository.insert(new Memo(id, content, validFrom, validUntil, occurredAt, null, null, kind,
                MemoOrganizeStatus.NONE, "[]", null, true, null, null));
        enqueueAfterCommit(id);
        return requireMemoView(id);
    }

    /**
     * 17.5.2 修改（docs/05 §2.3）：一个事务里做四件事——条件更新文档行（版本号不符时 409）、
     * 把修改前的原文写成修订快照、删掉全部旧切片、写入新正文；提交以后交给后台入库。
     * 全量替换，属于「纠错」；要追加业务版本请走 {@link #appendVersion}。
     */
    @Transactional
    public MemoView update(UUID id, Integer expectedVersion, String rawContent, MemoKind kind,
            Instant validFrom, Instant validUntil, Instant occurredAt) {
        if (expectedVersion == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new com.zhaokx.personalkb.common.api.FieldError("version", "修改必须带版本号")));
        }
        String content = contentValidator.requireValidContent(rawContent);
        MemoContentValidator.requireValidFromBeforeValidUntil(validFrom, validUntil);
        MemoView current = requireMutableMemo(id);
        memoRepository.lockScope(current.categoryId());
        current = requireMutableMemo(id);
        boolean updated = memoRepository.updateDocumentRowForMemoEdit(id, MemoTitle.of(content), expectedVersion);
        if (!updated) {
            throw new ApiException(ErrorCode.MEMO_VERSION_CONFLICT, "这条备忘已经在别处改过，请刷新后再改");
        }
        memoRepository.insertRevision(new MemoRevision(UUID.randomUUID(), 0L, id, current.version(),
                current.content(), current.kind(), current.validFrom(), current.validUntil(),
                MemoChangeType.CORRECTION.name(), "修改前原文", Instant.now()));
        // docs/05 §2.3 评审批次：不在这里删旧切片。旧切片属于最后已发布版本，继续服务到
        // 新切片在后台入库里原子切换（published_ingest_revision）；失败时旧版本仍可检索。
        memoRepository.updateBody(id, content, kind, validFrom, validUntil, occurredAt);
        enqueueAfterCommit(id);
        return requireMemoView(id);
    }

    /**
     * docs/05 §2.3：追加业务版本——不覆盖原文，新建一条同知识库备忘，并在旧条上留一条
     * VERSION 修订说明。旧条是否被取代、何时失效仍由用户显式操作（或有效区间）决定，
     * 避免新条还没入库就把旧条藏起来。
     */
    @Transactional
    public MemoView appendVersion(UUID id, String rawContent, MemoKind kind,
            Instant validFrom, Instant validUntil, Instant occurredAt) {
        String content = contentValidator.requireValidContent(rawContent);
        MemoContentValidator.requireValidFromBeforeValidUntil(validFrom, validUntil);
        MemoView current = requireMutableMemo(id);
        memoRepository.lockScope(current.categoryId());
        current = requireMutableMemo(id);
        UUID newId = UUID.randomUUID();
        documentRepository.insert(new Document(newId, current.categoryId(), SourceType.MEMO,
                MemoTitle.of(content), DocumentStatus.PENDING, null, null, null, null, null, null,
                null, null, null, null, 0, 0, null, null, 0, 0, null, null, null));
        memoRepository.insert(new Memo(newId, content, validFrom, validUntil, occurredAt, null, null, kind,
                MemoOrganizeStatus.NONE, "[]", null, true, null, null));
        memoRepository.insertRevision(new MemoRevision(UUID.randomUUID(), 0L, id, current.version(),
                current.content(), current.kind(), current.validFrom(), current.validUntil(),
                MemoChangeType.VERSION.name(), "追加业务版本 " + newId, Instant.now()));
        enqueueAfterCommit(newId);
        return requireMemoView(newId);
    }

    /** docs/05 §2.3：按版本倒序回看纠错前的原文快照。 */
    @Transactional(readOnly = true)
    public List<MemoRevision> revisions(UUID id) {
        requireMemoView(id);
        return memoRepository.findRevisions(id);
    }

    /**
     * 17.4.2 / docs/05 §2.1 删除：默认改为归档（软删除）。不删行、不动取代关系，
     * 被它取代的旧备忘**保持失效**，不会因为删掉新证据而悄悄复活；要恢复旧值必须显式撤销取代。
     */
    @Transactional
    public void archive(UUID id) {
        MemoView current = requireMemoView(id);
        memoRepository.lockScope(current.categoryId());
        memoRepository.archive(id);
    }

    /** docs/05 §2.1 恢复：清归档标记；被取代的旧备忘仍需显式撤销取代。 */
    @Transactional
    public MemoView restore(UUID id) {
        MemoView current = requireMemoView(id);
        if (current.isPurged()) {
            throw new ApiException(ErrorCode.MEMO_ARCHIVE_CONFLICT,
                    "这条备忘的正文已经被显式清除，不能恢复");
        }
        memoRepository.lockScope(current.categoryId());
        memoRepository.restore(id);
        return requireMemoView(id);
    }

    /**
     * docs/05 §2.1 清除正文：显式隐私动作。删切片、清正文与引用快照正文，保留归档墓碑行与取代链。
     * 清除后任何检索都不会再命中这条备忘。
     */
    @Transactional
    public MemoView purge(UUID id) {
        MemoView current = requireMemoView(id);
        memoRepository.lockScope(current.categoryId());
        // 先锁文档行并推进入库代号（markPurged 里做），再删切片：与后台入库的最后写入串行化，
        // 避免“先删切片、后台又插入”的窗口。两步在同一事务里，对读取方仍是原子生效。
        memoRepository.markPurged(id, PURGED_TITLE);
        chunkRepository.deleteByDocument(id);
        return requireMemoView(id);
    }

    /** 17.4.2 设或清除有效期：两条一起全量替换；不触发重新向量化，对下一次检索立即生效。 */
    @Transactional
    public MemoView updateValidity(UUID id, Instant validFrom, Instant validUntil) {
        MemoView current = requireMutableMemo(id);
        memoRepository.lockScope(current.categoryId());
        MemoContentValidator.requireValidFromBeforeValidUntil(validFrom, validUntil);
        memoRepository.updateValidity(id, validFrom, validUntil);
        return requireMemoView(id);
    }

    /**
     * 17.4.2 标失效：有效期至取服务器的现在；生效时间晚于现在时一并清空，
     * 否则会出现生效晚于失效的矛盾。用服务器时间，手机时钟不准也不会标错。
     */
    @Transactional
    public MemoView invalidate(UUID id) {
        MemoView current = requireMutableMemo(id);
        memoRepository.lockScope(current.categoryId());
        current = requireMutableMemo(id);
        Instant now = Instant.now();
        Instant clearedValidFrom = current.validFrom() != null && current.validFrom().isAfter(now)
                ? null : current.validFrom();
        memoRepository.updateValidity(id, clearedValidFrom, now);
        return requireMemoView(id);
    }

    /**
     * 17.4.2 取代（docs/05 §2.2）：路径里的 {id} 是被取代的旧备忘。在范围锁内复查：
     * 旧条可改挂；目标同库、当前可用于检索（READY、未归档、未被取代、此刻有效）；
     * 不形成自环或传递环；通过以后写入取代关系，取代发生的时间取服务器现在。
     */
    @Transactional
    public MemoView supersede(UUID id, UUID byMemoId) {
        if (byMemoId == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new com.zhaokx.personalkb.common.api.FieldError("byMemoId", "byMemoId 必填")));
        }
        MemoView oldMemo = requireMemoView(id);
        memoRepository.lockScope(oldMemo.categoryId());
        oldMemo = requireMemoView(id);
        MemoView newMemo = requireMemoView(byMemoId);
        if (id.equals(byMemoId)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new com.zhaokx.personalkb.common.api.FieldError("byMemoId", "两条不能是同一条备忘")));
        }
        if (oldMemo.isArchived() || oldMemo.isPurged()) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT,
                    "这条备忘已归档或已清除正文，不能设置取代");
        }
        if (!oldMemo.categoryId().equals(newMemo.categoryId())) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT,
                    "两条备忘不在同一知识库，不能互相取代");
        }
        requireRetrievableTarget(newMemo);
        if (memoRepository.supersedeChainContains(byMemoId, id)) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CYCLE,
                    "这次取代会形成循环（目标已经或将要被这条备忘取代），已拒绝");
        }
        boolean marked = memoRepository.markSuperseded(id, byMemoId, Instant.now());
        if (!marked) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT,
                    "这条备忘已经被另一条取代，要改挂请先撤销");
        }
        return requireMemoView(id);
    }

    /** 17.4.2 撤销取代：显式动作。两列一起清掉；没有取代关系时照样返回成功，重复点不报错。 */
    @Transactional
    public MemoView unsupersede(UUID id) {
        MemoView current = requireMemoView(id);
        memoRepository.lockScope(current.categoryId());
        memoRepository.clearSupersede(id);
        return requireMemoView(id);
    }

    /** docs/05 §2.2：目标必须当前可用于检索；不满足时返回明确冲突，而不是先隐藏旧值。 */
    private void requireRetrievableTarget(MemoView target) {
        Instant now = Instant.now();
        if (target.isArchived() || target.isPurged()) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT,
                    "目标备忘已归档或已清除正文，当前不可用于检索");
        }
        if (target.isSuperseded()) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT,
                    "目标备忘已经被另一条取代，当前不可用于检索");
        }
        if (target.processingStatus() != DocumentStatus.READY) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT,
                    "目标备忘还没有完成入库（当前状态 " + target.processingStatus() + "），不能立即取代旧备忘");
        }
        if (target.validFrom() != null && target.validFrom().isAfter(now)) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT,
                    "目标备忘还没到生效时间，当前不可用于检索");
        }
        if (target.validUntil() != null && !target.validUntil().isAfter(now)) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT,
                    "目标备忘已经过期，当前不可用于检索");
        }
    }

    /** 17.4.1：不传进预置库（不在时 404）；传了必须存在。 */
    private UUID requireCategoryId(UUID categoryIdParam) {
        if (categoryIdParam == null) {
            if (!memoRepository.presetCategoryExists(JdbcClientMemoRepository.PRESET_MEMO_CATEGORY_ID)) {
                throw new ApiException(ErrorCode.NOT_FOUND,
                        "预置的备忘知识库不存在且无法自动重建，请先重建或指定知识库");
            }
            return JdbcClientMemoRepository.PRESET_MEMO_CATEGORY_ID;
        }
        if (!documentRepository.categoryExists(categoryIdParam)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "知识库不存在");
        }
        return categoryIdParam;
    }

    private MemoView requireMemoView(UUID id) {
        return memoRepository.findViewByDocumentId(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "备忘不存在"));
    }

    /** 编辑类操作：归档或清除正文的条目先拒绝，避免在墓碑上继续写。 */
    private MemoView requireMutableMemo(UUID id) {
        MemoView view = requireMemoView(id);
        if (view.isPurged()) {
            throw new ApiException(ErrorCode.MEMO_ARCHIVE_CONFLICT, "这条备忘的正文已经被显式清除，不能继续修改");
        }
        if (view.isArchived()) {
            throw new ApiException(ErrorCode.MEMO_ARCHIVE_CONFLICT, "这条备忘已归档，请先恢复再修改");
        }
        return view;
    }

    private void enqueueAfterCommit(UUID documentId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submitIngestion(documentId);
                }
            });
        } else {
            submitIngestion(documentId);
        }
    }

    private void submitIngestion(UUID documentId) {
        try {
            worker.enqueue(documentId);
        } catch (RuntimeException ex) {
            log.warn("备忘 {} 入队失败，文档行停在待处理，等巡检重新入队: {}", documentId, ex.getMessage());
        }
    }
}
