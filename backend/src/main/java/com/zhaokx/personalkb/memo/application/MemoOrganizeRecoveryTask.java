package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository.PendingRecovery;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 17.8.1/17.8.3 启动恢复：进程在「置 PENDING 后、模型结果落库前」崩溃时，重启后不能永久卡在 PENDING。
 *
 * <p>复用现有后台恢复入口（ApplicationReadyEvent，与 IngestionWorker/MemoPresetCategoryTask 同一做法）
 * 和事务级 advisory lock（同一时刻只让一个实例扫描；多实例并发时另有 version/READY/PENDING 条件写入兜底）：
 * <ul>
 *   <li>已有 ADOPTED/IGNORED 建议项：保留用户决定，只把状态收尾为 SUCCEEDED（不再调模型覆盖）；</li>
 *   <li>文档 READY：按当前 version/ingestRevision 重投同一队列，结果仍受 version 守卫，旧任务不会覆盖新版本；</li>
 *   <li>文档不是 READY（入库失败/未完成）：置 FAILED 终态并清空建议；若之后重新 READY，READY 事件会再次触发；</li>
 * </ul>
 * 只扫一轮，不设无限重试；模型失败/超时仍按 17.8.3 收尾成 FAILED。
 */
@Component
public class MemoOrganizeRecoveryTask {

    /** 单次启动恢复的上限：避免异常数据把启动拖住。 */
    public static final int RECOVERY_LIMIT = 200;

    private static final Logger log = LoggerFactory.getLogger(MemoOrganizeRecoveryTask.class);

    private final MemoOrganizeRepository organizeRepository;
    private final MemoOrganizeWorker worker;
    private final MemoProperties properties;
    private final TransactionTemplate transactionTemplate;

    public MemoOrganizeRecoveryTask(MemoOrganizeRepository organizeRepository, MemoOrganizeWorker worker,
            MemoProperties properties, TransactionTemplate transactionTemplate) {
        this.organizeRepository = organizeRepository;
        this.worker = worker;
        this.properties = properties;
        this.transactionTemplate = transactionTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        recover();
    }

    /** 执行一轮恢复；返回重投/收尾/保留的条数，便于测试与日志。 */
    public RecoveryOutcome recover() {
        if (!properties.organizeEnabled()) {
            // FR-L3：总开关关闭时不生成、不调模型；既有待定记录保持原样，不替用户处置。
            return new RecoveryOutcome(0, 0, 0);
        }
        List<PendingRecovery> rows = transactionTemplate.execute(status -> {
            if (!organizeRepository.tryLockRecovery()) {
                return List.of();
            }
            return organizeRepository.findPendingForRecovery(RECOVERY_LIMIT);
        });
        if (rows == null || rows.isEmpty()) {
            return new RecoveryOutcome(0, 0, 0);
        }
        int requeued = 0;
        int failed = 0;
        int kept = 0;
        Instant now = Instant.now();
        for (PendingRecovery row : rows) {
            if (row.hasHandledSuggestion()) {
                // 用户已经采纳/忽略过：不能被重启后的新建议覆盖，直接收尾到 SUCCEEDED。
                if (organizeRepository.settlePendingKeepingSuggestions(row.documentId(), row.version(),
                        row.ingestRevision(), now)) {
                    kept++;
                }
                continue;
            }
            if (row.documentStatus() == DocumentStatus.READY) {
                worker.enqueue(new MemoOrganizeJob(row.documentId(), row.version(), row.ingestRevision()));
                requeued++;
            } else if (organizeRepository.failPending(row.documentId(), row.version(), now)) {
                // 入库失败/长期未完成：给明确终态；之后若重新 READY，事件会再次触发。
                failed++;
            }
        }
        if (requeued > 0 || failed > 0 || kept > 0) {
            log.info("整理建议启动恢复：重投 {} 条，保留用户决定收尾 {} 条，不可恢复置 FAILED {} 条",
                    requeued, kept, failed);
        }
        return new RecoveryOutcome(requeued, failed, kept);
    }

    /** 一轮恢复结果（测试断言用）。 */
    public record RecoveryOutcome(int requeued, int failed, int kept) {
    }
}
