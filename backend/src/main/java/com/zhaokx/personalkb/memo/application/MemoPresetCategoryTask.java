package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.infrastructure.persistence.JdbcClientMemoRepository;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.stereotype.Component;

/**
 * 17.2.3 预置"备忘"知识库的启动巡检：固定编号的行不在就按固定编号和固定名称重建一个空的；
 * 名称已经被别的库占用时重建不了，记一条警告，应用照常启动（此时不带知识库保存返回 404）。
 * 写法照 16.10 的启动回填：启动后延迟单线程执行一次，间隔可配（集成测试用）。
 */
@Component
public class MemoPresetCategoryTask implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(MemoPresetCategoryTask.class);

    /** 17.2.3 的固定名称与固定描述（17.11：不做成配置项的常量）。 */
    public static final String PRESET_NAME = "备忘";
    public static final String PRESET_DESCRIPTION =
            "随手记下的备忘：联系人、安排、临时信息等碎片记录，带记录时间和有效期。";

    private final MemoRepository memoRepository;
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().name("memo-preset-category").daemon(true).factory());
    private final long initialDelayMs;
    private volatile boolean started;

    public MemoPresetCategoryTask(MemoRepository memoRepository,
            @Value("${app.memo.preset-category-initial-delay-ms:60000}") long initialDelayMs) {
        this.memoRepository = memoRepository;
        this.initialDelayMs = initialDelayMs;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (started) {
            return;
        }
        started = true;
        scheduler.schedule(this::runOnce, initialDelayMs, TimeUnit.MILLISECONDS);
    }

    /** 手动触发一轮巡检（集成测试用），返回本轮是否重建了预置库。 */
    public boolean runOnce() {
        java.util.UUID presetId = JdbcClientMemoRepository.PRESET_MEMO_CATEGORY_ID;
        if (memoRepository.presetCategoryExists(presetId)) {
            return false;
        }
        boolean rebuilt = memoRepository.rebuildPresetCategory(presetId, PRESET_NAME, PRESET_DESCRIPTION);
        if (rebuilt) {
            log.info("预置的备忘知识库缺失，已按固定编号重建");
        } else {
            log.warn("预置的备忘知识库缺失，但名称{}已被别的知识库占用，重建不了；应用照常启动，"
                            + "不带知识库保存备忘会返回 404", PRESET_NAME);
        }
        return rebuilt;
    }

    @Override
    public void destroy() {
        scheduler.shutdownNow();
    }
}
