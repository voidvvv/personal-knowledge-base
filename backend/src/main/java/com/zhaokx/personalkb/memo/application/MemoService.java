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
import com.zhaokx.personalkb.memo.domain.MemoKind;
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
 * 17.4 / 17.5 备忘的写侧：保存、修改、删除、有效期、标失效、取代与撤销取代。
 * 事务边界在本层（12.2）。保存与修改在事务提交以后交给后台入库（17.5.1），
 * 入队失败不影响响应，文档行停在待处理，巡检会重新入队。
 */
@Service
public class MemoService {

    private static final Logger log = LoggerFactory.getLogger(MemoService.class);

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
            Instant validFrom, Instant validUntil) {
        String content = contentValidator.requireValidContent(rawContent);
        UUID categoryId = requireCategoryId(categoryIdParam);
        MemoContentValidator.requireValidFromBeforeValidUntil(validFrom, validUntil);
        UUID id = UUID.randomUUID();
        documentRepository.insert(new Document(id, categoryId, SourceType.MEMO, MemoTitle.of(content),
                DocumentStatus.PENDING, null, null, null, null, null, null, null, null, null, null,
                0, 0, null, null, 0, 0, null, null, null));
        memoRepository.insert(new Memo(id, content, validFrom, validUntil, null, null, kind,
                MemoOrganizeStatus.NONE, "[]", null, true, null, null));
        enqueueAfterCommit(id);
        return requireMemoView(id);
    }

    /**
     * 17.5.2 修改：一个事务里做三件事——条件更新文档行（版本号不符时 409）、
     * 删掉全部旧切片、写入新正文；提交以后交给后台入库。全量替换。
     */
    @Transactional
    public MemoView update(UUID id, Integer expectedVersion, String rawContent, MemoKind kind,
            Instant validFrom, Instant validUntil) {
        if (expectedVersion == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new com.zhaokx.personalkb.common.api.FieldError("version", "修改必须带版本号")));
        }
        String content = contentValidator.requireValidContent(rawContent);
        MemoContentValidator.requireValidFromBeforeValidUntil(validFrom, validUntil);
        requireMemoView(id);
        boolean updated = memoRepository.updateDocumentRowForMemoEdit(id, MemoTitle.of(content), expectedVersion);
        if (!updated) {
            throw new ApiException(ErrorCode.MEMO_VERSION_CONFLICT, "这条备忘已经在别处改过，请刷新后再改");
        }
        chunkRepository.deleteByDocument(id);
        memoRepository.updateBody(id, content, kind, validFrom, validUntil);
        enqueueAfterCommit(id);
        return requireMemoView(id);
    }

    /**
     * 17.4.2 删除：物理删除，任何处理状态下都允许。一个事务里先清掉别的备忘
     * 指向这一条的取代关系（两列一起），再删文档行；备忘行、切片、解析文本随外键级联删除。
     */
    @Transactional
    public void delete(UUID id) {
        requireMemoView(id);
        memoRepository.clearSupersededPointingTo(id);
        if (!memoRepository.deleteMemoDocument(id)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "备忘不存在");
        }
    }

    /** 17.4.2 设或清除有效期：两条一起全量替换；不触发重新向量化，对下一次检索立即生效。 */
    @Transactional
    public MemoView updateValidity(UUID id, Instant validFrom, Instant validUntil) {
        requireMemoView(id);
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
        MemoView current = requireMemoView(id);
        Instant now = Instant.now();
        Instant clearedValidFrom = current.validFrom() != null && current.validFrom().isAfter(now)
                ? null : current.validFrom();
        memoRepository.updateValidity(id, clearedValidFrom, now);
        return requireMemoView(id);
    }

    /**
     * 17.4.2 取代：路径里的 {id} 是被取代的旧备忘，四步核对按顺序做；
     * 通过以后写入取代关系，取代发生的时间取服务器的现在。
     */
    @Transactional
    public MemoView supersede(UUID id, UUID byMemoId) {
        if (byMemoId == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new com.zhaokx.personalkb.common.api.FieldError("byMemoId", "byMemoId 必填")));
        }
        requireMemoView(id);
        requireMemoView(byMemoId);
        if (id.equals(byMemoId)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new com.zhaokx.personalkb.common.api.FieldError("byMemoId", "两条不能是同一条备忘")));
        }
        boolean marked = memoRepository.markSuperseded(id, byMemoId, Instant.now());
        if (!marked) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT,
                    "这条备忘已经被另一条取代，要改挂请先撤销");
        }
        return requireMemoView(id);
    }

    /** 17.4.2 撤销取代：两列一起清掉。没有取代关系时照样返回成功，重复点不报错。 */
    @Transactional
    public MemoView unsupersede(UUID id) {
        requireMemoView(id);
        memoRepository.clearSupersede(id);
        return requireMemoView(id);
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
