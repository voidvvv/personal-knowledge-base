package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.memo.application.MemoFactService;
import com.zhaokx.personalkb.memo.application.MemoService;
import com.zhaokx.personalkb.memo.domain.MemoFact;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * docs/05 §2.9 复审阻塞项 1：清除与事实写入共用同一把生命周期锁。
 * 事实创建/更新先拿与 purge 相同的类别锁、锁后重读备忘录与事实；这里用两个真实事务
 * 同时提交，断言最终不会留下已清除的值/证据，且没有死锁或超时。
 */
class MemoLifecycleLockIntegrationTest extends AbstractIntegrationTest {

    private static final String SUBJECT = "并发项目";
    private static final String ATTRIBUTE = "值班电话";

    @Autowired
    private MemoService memoService;

    @Autowired
    private MemoFactService factService;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    void createFactConcurrentWithPurge_noFactWithoutPurge() throws Exception {
        for (int round = 0; round < 5; round++) {
            UUID memoId = seedMemo();
            runConcurrently(
                    () -> {
                        try {
                            factService.create(memoId, SUBJECT, ATTRIBUTE, "PHONE", "13800000001",
                                    Instant.now().minusSeconds(60), null, 0, null, "证据一", true);
                        } catch (ApiException ex) {
                            assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MEMO_ARCHIVE_CONFLICT);
                        }
                    },
                    () -> memoService.purge(memoId));
            assertPurgedWithoutValueOrEvidence(memoId);
        }
    }

    @Test
    void updateFactConcurrentWithPurge_noFactWithoutPurge() throws Exception {
        for (int round = 0; round < 5; round++) {
            UUID memoId = seedMemo();
            MemoFact fact = factService.create(memoId, SUBJECT, ATTRIBUTE, "PHONE", "13800000002",
                    Instant.now().minusSeconds(60), null, 0, null, "旧证据", true);
            runConcurrently(
                    () -> {
                        try {
                            factService.update(memoId, fact.id(), "PHONE", "13900000002",
                                    Instant.now().minusSeconds(60), null, 0, null, "新证据", true);
                        } catch (ApiException ex) {
                            assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MEMO_ARCHIVE_CONFLICT);
                        }
                    },
                    () -> memoService.purge(memoId));
            assertPurgedWithoutValueOrEvidence(memoId);
        }
    }

    private void assertPurgedWithoutValueOrEvidence(UUID memoId) {
        assertThat(jdbcClient.sql("SELECT purged_at IS NOT NULL FROM kb_memo WHERE document_id = :id")
                .param("id", memoId).query(Boolean.class).single()).isTrue();
        assertThat(jdbcClient.sql("""
                        SELECT count(*) FROM kb_memo_fact
                        WHERE document_id = :id AND (value_text <> '' OR evidence_text IS NOT NULL)
                        """).param("id", memoId).query(Long.class).single()).isZero();
    }

    private void runConcurrently(Runnable left, Runnable right) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> first = pool.submit(() -> {
                ready.countDown();
                await(start);
                left.run();
            });
            Future<?> second = pool.submit(() -> {
                ready.countDown();
                await(start);
                right.run();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            first.get(15, TimeUnit.SECONDS);
            second.get(15, TimeUnit.SECONDS);
        } finally {
            start.countDown();
            pool.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    /** 直插一条 READY 备忘（不经接口，避免后台入库干扰并发窗口）。 */
    private UUID seedMemo() {
        UUID categoryId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO kb_category (id, name, description, version) VALUES (:id, :name, null, 0)")
                .param("id", categoryId).param("name", "并发事实-" + id).update();
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status,
                    published_ingest_revision, ingest_revision)
                VALUES (:id, :categoryId, 'MEMO', '并发事实备忘', 'READY', 0, 0)
                """).param("id", id).param("categoryId", categoryId).update();
        jdbcClient.sql("INSERT INTO kb_memo (document_id, content) VALUES (:id, '并发事实备忘')")
                .param("id", id).update();
        return id;
    }
}
