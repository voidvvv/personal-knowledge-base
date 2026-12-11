package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.document.domain.MemoReadyEvent;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 17.8.1 整理建议的独立队列：不占用入库的两个线程，单独排队、单独执行。
 *
 * <p>READY 事件在入库事务内同步到达：先把 organize_status 置为 PENDING（与 READY 同一事务，
 * 前端轮询不会漏掉中间态），提交后再入队。开关关闭时不置 PENDING、不入队。
 * <p>去重用 (documentId, version, ingestRevision)：同一条同版本同发布代的重复任务只跑一次；
 * OCR 重新识别只改已发布代号、不改 version，因此会形成新的任务身份；旧发布代任务即使
 * 晚到也会被结果落库的 version + published_ingest_revision 条件挡掉。
 */
@Component
public class MemoOrganizeWorker {

    public static final int QUEUE_CAPACITY = 100;

    private static final Logger log = LoggerFactory.getLogger(MemoOrganizeWorker.class);

    private final MemoProperties properties;
    private final MemoOrganizeRepository organizeRepository;
    private final MemoOrganizeService organizeService;
    private final ThreadPoolExecutor executor;
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    public MemoOrganizeWorker(MemoProperties properties, MemoOrganizeRepository organizeRepository,
            MemoOrganizeService organizeService) {
        this.properties = properties;
        this.organizeRepository = organizeRepository;
        this.organizeService = organizeService;
        this.executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(QUEUE_CAPACITY),
                Thread.ofPlatform().name("memo-organize-", 0).daemon(true).factory());
    }

    /**
     * 17.8.1：入库置 READY 的同一事务里收到事件。先条件置 PENDING（版本守卫），
     * 提交后入队。置不上时再确认「该版本此刻已经是 PENDING」——崩溃后重启的同版本重投、
     * 同一 READY 事件的重复投递都要继续入队；队列按 (documentId, version, ingestRevision) 去重。
     */
    @EventListener
    public void onMemoReady(MemoReadyEvent event) {
        if (!properties.organizeEnabled()) {
            return;
        }
        boolean marked = organizeRepository.markPending(event.documentId(), event.version(),
                event.ingestRevision(), Instant.now());
        if (!marked && !organizeRepository.isPendingForVersionAndRevision(event.documentId(),
                event.version(), event.ingestRevision())) {
            return;
        }
        MemoOrganizeJob job = new MemoOrganizeJob(event.documentId(), event.version(),
                event.ingestRevision());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    enqueue(job);
                }
            });
        } else {
            enqueue(job);
        }
    }

    /** 入队；同一条同版本的任务已在队列/执行中时直接忽略（重复任务不重复调用模型）。 */
    public boolean enqueue(MemoOrganizeJob job) {
        if (!inFlight.add(job.key())) {
            return true;
        }
        try {
            executor.execute(() -> processSafely(job));
            return true;
        } catch (RejectedExecutionException ex) {
            inFlight.remove(job.key());
            log.info("整理建议队列已满，备忘 {} 本版不再生成建议", job.documentId());
            // 入队失败发生在入库事务的 afterCommit 里：这时旧事务资源还绑在同步器上，
            // 直接开 REQUIRED 事务会撞上已完成的事务；用独立虚拟线程收尾成 FAILED。
            Thread.ofVirtual().name("memo-organize-fail-", 0).start(
                    () -> organizeService.markEnqueueFailed(job));
            return false;
        }
    }

    private void processSafely(MemoOrganizeJob job) {
        try {
            organizeService.process(job);
        } catch (RuntimeException ex) {
            // 兜底：不让线程池吞掉异常；整理失败不影响备忘本身（FR-L4）
            log.error("备忘 {} 的整理任务出现未预期异常", job.documentId(), ex);
        } finally {
            inFlight.remove(job.key());
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
