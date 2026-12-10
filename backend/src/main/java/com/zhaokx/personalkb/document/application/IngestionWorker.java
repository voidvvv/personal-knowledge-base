package com.zhaokx.personalkb.document.application;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.IngestProperties;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.UUID;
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
 * 8.1 后台 Worker：平台线程池（INGEST_WORKER_THREADS 个线程，队列 100）。
 * 入队失败（队列满）不报错——文档保持 PENDING，由巡检任务稍后重新入队。
 * 应用启动时执行一次巡检，之后默认每 15 分钟一次（20.8/D94，INGEST_INSPECTION_INTERVAL_MS）：
 * 重置卡住的任务、自动重试瞬时失败、重新入队待处理文档。上传后的处理触发不依赖巡检
 * （保存后直接入队），中断恢复靠启动巡检与定时巡检兜底。
 */
@Component
public class IngestionWorker {

    public static final int QUEUE_CAPACITY = 100;
    public static final int INSPECTION_PENDING_LIMIT = 50;
    /** 6.5 巡检：PROCESSING 超过 10 分钟没有状态变化视为卡住。 */
    public static final int STALE_PROCESSING_MINUTES = 10;
    /** 8.1：瞬时错误自动重试上限（processing_attempts 达到即停）。 */
    public static final int MAX_PROCESSING_ATTEMPTS = 3;
    /** 瞬时错误码（8.1）：这些失败可由巡检自动重试。 */
    public static final List<String> TRANSIENT_ERROR_CODES = List.of(
            ErrorCode.EMBEDDING_FAILED.name(),
            ErrorCode.EMBEDDING_UPSTREAM_ERROR.name(),
            ErrorCode.EMBEDDING_TIMEOUT.name());

    private static final Logger log = LoggerFactory.getLogger(IngestionWorker.class);

    private final DocumentProcessingService processingService;
    private final DocumentRepository documentRepository;
    private final ThreadPoolExecutor executor;

    public IngestionWorker(DocumentProcessingService processingService,
            DocumentRepository documentRepository,
            IngestProperties ingestProperties) {
        this.processingService = processingService;
        this.documentRepository = documentRepository;
        this.executor = new ThreadPoolExecutor(ingestProperties.workerThreads(), ingestProperties.workerThreads(),
                0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(QUEUE_CAPACITY),
                Thread.ofPlatform().name("ingest-worker-", 0).factory());
    }

    /** 入队；返回是否全部入队成功（队列满时返回 false，文档保持 PENDING）。 */
    public boolean enqueue(UUID documentId) {
        try {
            executor.execute(() -> processSafely(documentId));
            return true;
        } catch (RejectedExecutionException ex) {
            log.info("入库队列已满，文档 {} 稍后由巡检任务重新入队", documentId);
            return false;
        }
    }

    private void processSafely(final UUID documentId) {
        try {
            processingService.process(documentId);
        } catch (Exception ex) {
            // 未预期异常兜底：不让线程池吞掉异常。A1 条件写入：仅当文档仍处于
            // PROCESSING 才置 FAILED，避免覆盖巡检重置/其他处理者的状态
            log.error("文档 {} 处理出现未预期异常", documentId, ex);
            documentRepository.markFailedIfProcessing(documentId,
                    ErrorCode.INTERNAL_ERROR.name(), "处理失败，请查看服务端日志");
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        inspect();
    }

    /** 巡检间隔默认 15 分钟（20.8，D94）；测试可通过 app.ingest.inspection-interval-ms 调大。 */
    @Scheduled(fixedDelayString = "${app.ingest.inspection-interval-ms:900000}")
    public void inspect() {
        int resetStale = documentRepository.resetStaleProcessing(STALE_PROCESSING_MINUTES);
        int resetFailed = documentRepository.resetFailedForAutoRetry(TRANSIENT_ERROR_CODES, MAX_PROCESSING_ATTEMPTS);
        List<UUID> pending = documentRepository.findPendingIds(INSPECTION_PENDING_LIMIT);
        for (UUID id : pending) {
            enqueue(id);
        }
        if (resetStale > 0 || resetFailed > 0 || !pending.isEmpty()) {
            log.info("巡检完成：重置卡住 {} 个，自动重试 {} 个，重新入队 {} 个", resetStale, resetFailed, pending.size());
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }
}
