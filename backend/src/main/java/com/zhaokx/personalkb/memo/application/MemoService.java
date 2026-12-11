package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.document.application.IngestionWorker;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.document.domain.SourceType;
import com.zhaokx.personalkb.memo.domain.Memo;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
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
 * 17.4 / 17.5 备忘的写侧：保存、修改、物理删除、有效期、标失效、取代与撤销取代。
 * 事务边界在本层（12.2）。保存与修改在事务提交以后交给后台入库（17.5.1），
 * 入队失败不影响响应，文档行停在待处理，巡检会重新入队。
 *
 * 删除与取代在知识库锁内执行，取代拒绝传递成环。
 */
@Service
public class MemoService {

    private static final Logger log = LoggerFactory.getLogger(MemoService.class);

    private final MemoRepository memoRepository;
    private final DocumentRepository documentRepository;
    private final MemoContentValidator contentValidator;
    private final IngestionWorker worker;
    private final MemoImageService memoImageService;
    private final MemoOrganizeRepository organizeRepository;

    public MemoService(MemoRepository memoRepository, DocumentRepository documentRepository,
            MemoProperties memoProperties, IngestionWorker worker, MemoImageService memoImageService,
            MemoOrganizeRepository organizeRepository) {
        this.memoRepository = memoRepository;
        this.documentRepository = documentRepository;
        this.contentValidator = new MemoContentValidator(memoProperties);
        this.worker = worker;
        this.memoImageService = memoImageService;
        this.organizeRepository = organizeRepository;
    }

    /**
     * 17.4.1 / 20.5 保存：一个事务里先写文档行（来源 MEMO，状态待处理）再写备忘行；
     * 带图时在同一个事务里校验并落盘图片（appendImages 的校验、空间检查与写行）。
     * 只有图片没有文字时正文存空串、标题存"图片备忘"（17.2.2）。
     * 返回的备忘对象在事务内装配——入队发生在提交以后，事务内读到的必然是待处理
     * （2026-12-10 评审批次：消灭「提交后事务外二次查询时异步入库已置为处理中」的竞态窗口）。
     * 不带知识库时进预置的"备忘"知识库，预置库不在且建不回来时 404。
     * JSON 收法不带图片（images 为空表），正文照旧必填——同一份校验（20.5 兼容约束）。
     */
    @Transactional
    public MemoView create(String rawContent, UUID categoryIdParam, MemoKind kind,
            Instant validFrom, Instant validUntil, Instant occurredAt,
            Boolean imageRecognitionEnabled, List<MemoImageService.NewMemoImage> images) {
        String content = contentValidator.requireValidContent(rawContent, !images.isEmpty());
        // 17.9.3：按条开关默认开；只有明确传 false 才关。
        boolean recognitionEnabled = imageRecognitionEnabled == null || imageRecognitionEnabled;
        UUID requestedCategoryId = categoryIdParam == null
                ? JdbcClientMemoRepository.PRESET_MEMO_CATEGORY_ID : categoryIdParam;
        memoRepository.lockScope(requestedCategoryId);
        UUID categoryId = requireCategoryId(categoryIdParam);
        MemoContentValidator.requireValidFromBeforeValidUntil(validFrom, validUntil);
        UUID id = UUID.randomUUID();
        documentRepository.insert(new Document(id, categoryId, SourceType.MEMO, MemoTitle.of(content),
                DocumentStatus.PENDING, null, null, null, null, null, null, null, null, null, null,
                0, 0, null, null, 0, 0, null, null, null));
        memoRepository.insert(new Memo(id, content, validFrom, validUntil, occurredAt, null, null, kind,
                MemoOrganizeStatus.NONE, "[]", null, recognitionEnabled, null, null));
        if (!images.isEmpty()) {
            memoImageService.appendImages(id, images);
        }
        enqueueAfterCommit(id);
        return requireMemoView(id);
    }

    /**
     * 17.5.2 修改（docs/05 §2.3）：一个事务里做四件事——条件更新文档行（版本号不符时 409）、
     * 把修改前的原文写成修订快照、删掉全部旧切片、写入新正文；提交以后交给后台入库。
     * 全量替换正文，旧切片继续服务到新内容发布。
     * 17.4.1 修改的 content 一栏是「规则同保存」：正文为空时，这条备忘已有图片就照常保存
     * （正文存空串、标题存"图片备忘"），没有图片仍拒绝（content 字段本身仍要求携带，
     * 只允许它是空的；JSON 与表单两种收法同一份校验）。
     */
    @Transactional
    public MemoView update(UUID id, Integer expectedVersion, String rawContent, MemoKind kind,
            Instant validFrom, Instant validUntil, Instant occurredAt,
            Boolean imageRecognitionEnabled) {
        if (expectedVersion == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new com.zhaokx.personalkb.common.api.FieldError("version", "修改必须带版本号")));
        }
        MemoView current = requireMemoView(id);
        String content = contentValidator.requireValidContent(rawContent, memoImageService.hasImages(id));
        MemoContentValidator.requireValidFromBeforeValidUntil(validFrom, validUntil);
        memoRepository.lockScope(current.categoryId());
        current = requireMemoView(id);
        boolean updated = memoRepository.updateDocumentRowForMemoEdit(id, MemoTitle.of(content), expectedVersion);
        if (!updated) {
            throw new ApiException(ErrorCode.MEMO_VERSION_CONFLICT, "这条备忘已经在别处改过，请刷新后再改");
        }
        // docs/05 §2.3 评审批次：不在这里删旧切片。旧切片属于最后已发布版本，继续服务到
        // 新切片在后台入库里原子切换（published_ingest_revision）；失败时旧版本仍可检索。
        memoRepository.updateBody(id, content, kind, validFrom, validUntil, occurredAt);
        // 17.9.3：按条识别开关随修改一起提交；只在明确给了新值时改。
        // 关闭会把未完成的图片置 DISABLED（已识别文字保留），打开会把 DISABLED 置回待识别并排队。
        if (imageRecognitionEnabled != null
                && imageRecognitionEnabled != current.imageRecognitionEnabled()) {
            memoImageService.applyRecognitionSwitch(id, imageRecognitionEnabled);
        }
        // 17.8.1：修改以后上一次的建议作废——清空建议、状态回 NONE；新的向量化 READY 后重新整理。
        // 旧的在途整理结果由 version 守卫丢弃（结果落库要求 d.version 仍是触发时的版本）。
        organizeRepository.clear(id);
        enqueueAfterCommit(id);
        return requireMemoView(id);
    }

    @Transactional
    public void delete(UUID id) {
        MemoView memo = requireMemoView(id);
        memoRepository.lockScope(memo.categoryId());
        // 20.5：在删除的同一个事务里先查出全部图片的存储键，提交以后按键尽力删除文件
        //（删除事务本身的逻辑——清引用快照、物理删除——不改，只挂这一个清理动作）
        memoImageService.collectKeysAndDeleteFilesAfterCommit(id);
        if (!memoRepository.deleteMemoDocument(id)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "备忘不存在");
        }
    }

    @Transactional
    public MemoView updateValidity(UUID id, Instant validFrom, Instant validUntil) {
        MemoView current = requireMemoView(id);
        memoRepository.lockScope(current.categoryId());
        MemoContentValidator.requireValidFromBeforeValidUntil(validFrom, validUntil);
        memoRepository.updateValidity(id, validFrom, validUntil);
        return requireMemoView(id);
    }

    /**
     * 17.8.4 采纳类别：只写 kind，不递增版本、不重新向量化、不改检索、不写事实。
     * 走专用更新而不是 update 全量替换，避免把正文/时间/发布边界一起动掉。
     */
    @Transactional
    public MemoView updateKind(UUID id, MemoKind kind) {
        MemoView current = requireMemoView(id);
        memoRepository.lockScope(current.categoryId());
        organizeRepository.updateKind(id, kind);
        return requireMemoView(id);
    }

    /**
     * 17.4.2 标失效：有效期至取服务器的现在；生效时间晚于现在时一并清空，
     * 否则会出现生效晚于失效的矛盾。用服务器时间，手机时钟不准也不会标错。
     */
    @Transactional
    public MemoView invalidate(UUID id) {
        MemoView current = requireMemoView(id);
        memoRepository.lockScope(current.categoryId());
        current = requireMemoView(id);
        Instant now = Instant.now();
        Instant clearedValidFrom = current.validFrom() != null && current.validFrom().isAfter(now)
                ? null : current.validFrom();
        memoRepository.updateValidity(id, clearedValidFrom, now);
        return requireMemoView(id);
    }

    /**
     * 17.4.2 取代（docs/05 §2.2）：路径里的 {id} 是被取代的旧备忘。在范围锁内复查：
     * 旧条可改挂；目标同库、当前可用于检索（READY、未被取代、此刻有效）；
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
