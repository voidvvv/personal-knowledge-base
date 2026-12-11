package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.config.MemoVisionProperties;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.memo.domain.Memo;
import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoImageRecognitionRequestedEvent;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 17.9 图片识别的执行侧与两个人工入口（改识别文字、重试）。
 *
 * <p>队列语义：
 * <ul>
 *   <li>一张图一次视觉调用，逐张执行；单张失败不影响其他图片与整条备忘。</li>
 *   <li>认领用条件 UPDATE（PENDING→PROCESSING + rec_claim_token），并发只有一个成功；
 *       完成/失败落库再按同一凭据条件更新，重复任务、删除、人工编辑、关闭开关之后
 *       迟到的结果都写不进去（17.9.3、docs/06 §2.5）。</li>
 *   <li>总开关/按条开关在执行前与每张图之前复查；关闭时不调用模型。</li>
 *   <li>单张调用失败最多再试一次；仍失败记 rec_error、状态 FAILED，不自动无限重试。</li>
 * </ul>
 *
 * <p>全部图片这一轮处理完以后只触发一次重新向量化（17.9.1 第 5 步），走
 * {@link MemoReindexer} 的入库代号边界，不动 version，也不覆盖用户正文。
 */
@Service
public class MemoImageRecognitionService {

    public static final int MAX_CALL_ATTEMPTS = 2;
    public static final int MAX_RECOGNIZED_TEXT_CHARS = 20_000;
    public static final int MAX_ROUNDS = 5;
    private static final long RETRY_BACKOFF_MILLIS = 500L;
    private static final int REC_ERROR_MAX_CHARS = 255;

    private static final Logger log = LoggerFactory.getLogger(MemoImageRecognitionService.class);

    private final MemoRepository memoRepository;
    private final MemoImageRepository imageRepository;
    private final FileStorage fileStorage;
    private final MemoVisionClient visionClient;
    private final MemoVisionProperties properties;
    private final MemoReindexer reindexer;
    private final ApplicationEventPublisher eventPublisher;

    public MemoImageRecognitionService(MemoRepository memoRepository,
            MemoImageRepository imageRepository, FileStorage fileStorage,
            MemoVisionClient visionClient, MemoVisionProperties properties,
            MemoReindexer reindexer, ApplicationEventPublisher eventPublisher) {
        this.memoRepository = memoRepository;
        this.imageRepository = imageRepository;
        this.fileStorage = fileStorage;
        this.visionClient = visionClient;
        this.properties = properties;
        this.reindexer = reindexer;
        this.eventPublisher = eventPublisher;
    }

    // ---------- 队列执行 ----------

    /**
     * 处理一条备忘当前所有可识别的图片。Worker 一条备忘只跑一个任务，
     * 因此同一备忘的多张图串行调用，完成后只重新向量化一次。
     */
    public void processDocument(UUID documentId) {
        boolean changed = false;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            Memo memo = memoRepository.findByDocumentId(documentId).orElse(null);
            if (!recognitionAllowed(memo)) {
                return;
            }
            List<MemoImage> ready = imageRepository.findReadyForRecognition(documentId, Instant.now());
            if (ready.isEmpty()) {
                break;
            }
            boolean roundChanged = false;
            for (MemoImage image : ready) {
                if (!recognitionAllowed(memoRepository.findByDocumentId(documentId).orElse(null))) {
                    break;
                }
                roundChanged |= recognizeOne(image);
            }
            changed |= roundChanged;
            if (!roundChanged) {
                break;
            }
        }
        if (changed) {
            reindexer.request(documentId);
        }
    }

    private boolean recognitionAllowed(Memo memo) {
        return memo != null && properties.enabled() && memo.imageRecognitionEnabled();
    }

    /** 认领并识别一张图；返回这张图的状态是否被本次调用改变（成功或失败都算）。 */
    private boolean recognizeOne(MemoImage image) {
        Instant now = Instant.now();
        UUID claimToken = UUID.randomUUID();
        if (!imageRepository.claimForRecognition(image.imageId(), claimToken, now)) {
            // 已被别的任务认领、已完成、已删除，或还没到重试时刻：直接跳过。
            return false;
        }
        byte[] content;
        try {
            content = fileStorage.read(image.storageKey());
        } catch (RuntimeException ex) {
            log.warn("备忘图片 {} 文件读取失败，识别记为失败: {}", image.imageId(), ex.getMessage());
            return fail(image, claimToken, "图片文件读取失败");
        }
        String text = callWithOneRetry(image, content, claimToken);
        if (text == null) {
            return false;
        }
        boolean saved = imageRepository.completeRecognition(image.imageId(), claimToken, text, Instant.now());
        if (!saved) {
            log.info("备忘图片 {} 的识别结果未落库：图片已删除、文字已被人工改过或开关已关闭", image.imageId());
        }
        return saved;
    }

    /** 17.9.3：失败最多再试一次；鉴权/配置错误不再重试。返回 null 表示已按失败落库。 */
    private String callWithOneRetry(MemoImage image, byte[] content, UUID claimToken) {
        RuntimeException lastError = null;
        for (int attempt = 1; attempt <= MAX_CALL_ATTEMPTS; attempt++) {
            try {
                return visionClient.describe(content, image.mimeType(), properties.timeoutSeconds());
            } catch (RuntimeException ex) {
                lastError = ex;
                log.warn("备忘图片 {} 识别失败（第 {} 次）: {}", image.imageId(), attempt,
                        MemoVisionClient.describeError(ex));
                if (MemoVisionClient.isConfigError(ex) || attempt >= MAX_CALL_ATTEMPTS) {
                    break;
                }
                sleepBeforeRetry(attempt);
            }
        }
        fail(image, claimToken, "视觉模型调用失败：" + MemoVisionClient.describeError(lastError));
        return null;
    }

    private void sleepBeforeRetry(int attempt) {
        try {
            Thread.sleep(RETRY_BACKOFF_MILLIS * attempt);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** 失败落库；条件更新失败（图片已删/已改/已关）也不报错，记录后返回 false。 */
    private boolean fail(MemoImage image, UUID claimToken, String message) {
        if (claimToken == null) {
            return false;
        }
        Instant now = Instant.now();
        Instant nextRetry = now.plusSeconds(backoffSeconds(image.recAttempts() + 1));
        boolean saved = imageRepository.failRecognition(image.imageId(), claimToken,
                truncate(message), now, nextRetry);
        if (!saved) {
            log.info("备忘图片 {} 的失败状态未落库：图片已删除、已改文字或开关已关闭", image.imageId());
        }
        return saved;
    }

    /** 失败后的退避提示值（分钟级）；手动重试不受它限制。文档未给数，取保守值。 */
    private static long backoffSeconds(int attempt) {
        return switch (attempt) {
            case 1 -> 30L;
            case 2 -> 120L;
            default -> 600L;
        };
    }

    private static String truncate(String message) {
        String safe = message == null || message.isBlank() ? "图片识别失败" : message;
        return safe.length() <= REC_ERROR_MAX_CHARS ? safe : safe.substring(0, REC_ERROR_MAX_CHARS);
    }

    // ---------- 人工改识别文字 ----------

    /** 17.9.3：改一张图的识别文字，标已改、清失败原因，整条重新向量化（不动 version）。 */
    @Transactional
    public MemoView updateText(UUID memoId, UUID imageId, String rawText) {
        MemoView memo = requireMemo(memoId);
        String text = rawText == null ? "" : rawText;
        if (text.length() > MAX_RECOGNIZED_TEXT_CHARS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new FieldError("text", "识别文字不能超过 "
                            + MAX_RECOGNIZED_TEXT_CHARS + " 个字符")));
        }
        boolean updated = imageRepository.updateRecognizedText(memoId, imageId,
                text.isBlank() ? null : text, Instant.now());
        if (!updated) {
            throw new ApiException(ErrorCode.NOT_FOUND, "图片不存在");
        }
        runAfterCommit(() -> reindexer.request(memoId));
        return requireMemo(memoId);
    }

    // ---------- 手动重试 ----------

    /**
     * 17.9.3：只重试失败的和卡在识别中超过时限的图片；已识别的与正常在途的不动。
     * 重复调用幂等；没有可重试的图片也正常返回。开关关闭时不调用模型、不排队。
     */
    @Transactional
    public MemoView retry(UUID memoId) {
        MemoView memo = requireMemo(memoId);
        if (!properties.enabled() || !memo.imageRecognitionEnabled()) {
            return requireMemo(memoId);
        }
        Instant now = Instant.now();
        Instant stuckBefore = now.minusSeconds(properties.claimTimeoutSeconds());
        int reset = imageRepository.retryFailedOrStuckForDocument(memoId, stuckBefore, now);
        if (reset > 0) {
            runAfterCommit(() -> eventPublisher.publishEvent(
                    new MemoImageRecognitionRequestedEvent(memoId)));
        }
        return requireMemo(memoId);
    }

    // ---------- 公共 ----------

    private MemoView requireMemo(UUID memoId) {
        return memoRepository.findViewByDocumentId(memoId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "备忘不存在"));
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
