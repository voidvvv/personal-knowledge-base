package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.config.MemoVisionProperties;
import com.zhaokx.personalkb.memo.domain.MemoImageRecognitionRequestedEvent;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 17.9.1 图片识别的独立队列：与入库的 2 个工作线程分开，视觉调用慢不能拖住入库。
 *
 * <p>去重按备忘编号：一条备忘同一时刻只有一个任务在跑，任务内部逐张串行识别。
 * 重复入队/重复点击/重启恢复不会重复调用同一张图——落库前的凭据条件更新兜底。
 * 队列满时任务丢弃，图片停在 PENDING，由巡检重新入队。
 *
 * <p>启动时执行一次巡检恢复未完成任务；之后按
 * MEMO_IMAGE_RECOGNITION_INSPECTION_INTERVAL_MS（默认 5 分钟）重置认领超时的图片并重新排队。
 */
@Component
public class MemoImageRecognitionWorker {

    public static final int QUEUE_CAPACITY = 100;
    public static final int INSPECTION_DOCUMENT_LIMIT = 50;
    public static final int WORKER_THREADS = 2;

    private static final Logger log = LoggerFactory.getLogger(MemoImageRecognitionWorker.class);

    private final MemoVisionProperties properties;
    private final MemoImageRepository imageRepository;
    private final MemoImageRecognitionService recognitionService;
    private final ThreadPoolExecutor executor;
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();
    /** 一条备忘已在跑时又收到入队请求（如识别途中追加新图）：跑完后再补一次，避免丢触发。 */
    private final Set<UUID> rerunRequested = ConcurrentHashMap.newKeySet();

    public MemoImageRecognitionWorker(MemoVisionProperties properties,
            MemoImageRepository imageRepository,
            MemoImageRecognitionService recognitionService) {
        this.properties = properties;
        this.imageRepository = imageRepository;
        this.recognitionService = recognitionService;
        this.executor = new ThreadPoolExecutor(WORKER_THREADS, WORKER_THREADS, 0L,
                TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(QUEUE_CAPACITY),
                Thread.ofPlatform().name("memo-vision-", 0).daemon(true).factory());
    }

    /** 写事务提交后收到入队请求；同一条备忘已在队列/执行中时直接忽略。 */
    @EventListener
    public void onRecognitionRequested(MemoImageRecognitionRequestedEvent event) {
        if (properties.enabled()) {
            enqueue(event.documentId());
        }
    }

    /** 入队；返回是否接受（队列满时返回 false，图片停在 PENDING 等巡检）。 */
    public boolean enqueue(UUID documentId) {
        if (!inFlight.add(documentId)) {
            rerunRequested.add(documentId);
            return true;
        }
        try {
            executor.execute(() -> processSafely(documentId));
            return true;
        } catch (RejectedExecutionException ex) {
            inFlight.remove(documentId);
            log.info("图片识别队列已满，备忘 {} 稍后由巡检重新入队", documentId);
            return false;
        }
    }

    private void processSafely(UUID documentId) {
        try {
            recognitionService.processDocument(documentId);
        } catch (RuntimeException ex) {
            // 单条失败不影响其他备忘；图片停在 PENDING/PROCESSING，由巡检重置再排。
            log.error("备忘 {} 的图片识别任务出现未预期异常", documentId, ex);
        } finally {
            inFlight.remove(documentId);
            if (rerunRequested.remove(documentId)) {
                enqueue(documentId);
            }
        }
    }

    /**
     * 重启恢复：进程重启后没有在途任务，所有 PROCESSING 认领都已失效，
     * 直接全部重置为 PENDING（不等认领超时），随后巡检重新排队。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (properties.enabled()) {
            try {
                int reset = imageRepository.resetStaleRecognition(Instant.now(), Instant.now());
                if (reset > 0) {
                    log.info("图片识别重启恢复：重置上次未完成的认领 {} 张", reset);
                }
            } catch (RuntimeException ex) {
                log.warn("图片识别重启恢复失败（交给巡检重试）: {}", ex.getMessage());
            }
        }
        inspect();
    }

    /** 巡检：重置认领超时的图片、把仍有待识别图片的备忘重新排队。 */
    @Scheduled(fixedDelayString = "${app.memo.vision.inspection-interval-ms:300000}")
    public void inspect() {
        if (!properties.enabled()) {
            return;
        }
        try {
            Instant now = Instant.now();
            int reset = imageRepository.resetStaleRecognition(
                    now.minusSeconds(properties.claimTimeoutSeconds()), now);
            List<UUID> pending = imageRepository.findDocumentIdsWithPendingRecognition(
                    INSPECTION_DOCUMENT_LIMIT);
            for (UUID documentId : pending) {
                enqueue(documentId);
            }
            if (reset > 0 || !pending.isEmpty()) {
                log.info("图片识别巡检完成：重置认领超时 {} 张，重新入队 {} 条备忘", reset, pending.size());
            }
        } catch (RuntimeException ex) {
            log.warn("图片识别巡检失败（下次再试）: {}", ex.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
