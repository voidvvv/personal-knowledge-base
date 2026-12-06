package com.zhaokx.personalkb.category.application;

import com.zhaokx.personalkb.category.domain.CategoryEmbeddingBackfillTarget;
import com.zhaokx.personalkb.category.domain.CategoryEmbeddingRepository;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import java.util.List;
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
 * 16.10 存量回填：应用启动 1 分钟后单线程执行一次，查出描述非空且
 * （缺向量行或向量行已过期）的知识库，逐库 embed + upsert。
 * 单库失败不中断整体，记 warning，下次启动巡检再补（巡检条件即"缺行或过期"）。
 * 间隔可用 app.category.embedding-backfill-initial-delay-ms 调大（集成测试用）。
 */
@Component
public class CategoryDescriptionEmbeddingTask implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(CategoryDescriptionEmbeddingTask.class);

    private final CategoryEmbeddingRepository embeddingRepository;
    private final EmbeddingGateway embeddingGateway;
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().name("category-embed-backfill").daemon(true).factory());
    private final long initialDelayMs;
    private volatile boolean started;

    public CategoryDescriptionEmbeddingTask(CategoryEmbeddingRepository embeddingRepository,
            EmbeddingGateway embeddingGateway,
            @Value("${app.category.embedding-backfill-initial-delay-ms:60000}") long initialDelayMs) {
        this.embeddingRepository = embeddingRepository;
        this.embeddingGateway = embeddingGateway;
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

    /** 手动触发一轮回填（集成测试用），返回本轮回填的知识库数。 */
    public int runOnce() {
        var targets = embeddingRepository.findBackfillTargets();
        int done = 0;
        for (CategoryEmbeddingBackfillTarget target : targets) {
            if (backfillOne(target)) {
                done++;
            }
        }
        if (done > 0) {
            log.info("描述向量回填完成：本轮回填 {} 个知识库", done);
        }
        return done;
    }

    /** 单库回填：embed + upsert；失败记 warning 返回 false，不中断整体。 */
    private boolean backfillOne(CategoryEmbeddingBackfillTarget target) {
        try {
            var batch = embeddingGateway.embed(List.of(target.description()));
            embeddingRepository.upsert(target.categoryId(), batch.vectors().getFirst(), batch.model());
            return true;
        } catch (Exception ex) {
            log.warn("知识库 {} 描述向量回填失败：{}。下次启动巡检再补", target.categoryId(), ex.getMessage());
            return false;
        }
    }

    @Override
    public void destroy() {
        scheduler.shutdownNow();
    }
}
