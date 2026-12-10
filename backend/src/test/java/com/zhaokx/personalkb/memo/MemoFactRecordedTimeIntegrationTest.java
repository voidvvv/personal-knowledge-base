package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.memo.application.MemoFactService;
import com.zhaokx.personalkb.memo.domain.MemoFact;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * docs/05 §2.11：同一事实操作只用一个“拿锁后的数据库时刻”。
 *
 * <p>固定复现：在另一个连接上持有类别 advisory lock，让事实写入卡在生命周期锁上；
 * 解锁后新事实的 recorded_at 与同一操作的 CLOSE/CONFIRM 修订必须相同且不早于锁释放，
 * 记录视角在操作时刻之前看到旧值、在操作时刻看到新值，不出现“旧区间已关闭、新事实未记录”的空窗。
 */
class MemoFactRecordedTimeIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MemoFactService factService;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private DataSource dataSource;

    @Test
    void lockWait_replacementUsesOneDatabaseTime_andNoRecordedGap() throws Exception {
        UUID memoId = seedMemo();
        String subject = "时间基准-" + UUID.randomUUID().toString().substring(0, 8);
        MemoFact old = factService.create(memoId, subject, "值班电话", "PHONE", "13800000001",
                Instant.now().minusSeconds(3600), null, 0, null, "旧证据", true);

        UUID categoryId = categoryOf(memoId);
        try (Connection lockConnection = dataSource.getConnection()) {
            lockCategory(lockConnection, categoryId);
            Instant releaseAt;
            MemoFact replacement;
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<MemoFact> future = pool.submit(() -> factService.create(memoId, subject, "值班电话",
                        "PHONE", "13900000001", Instant.now().minusSeconds(30), null, 0, null,
                        "新证据", true));
                Thread.sleep(300);
                assertThat(future.isDone()).as("应被类别锁挡住").isFalse();
                releaseAt = databaseNow();
                unlockCategory(lockConnection, categoryId);
                replacement = future.get(15, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }

            Instant op = replacement.recordedAt();
            assertThat(op).as("操作时刻必须晚于锁释放").isAfterOrEqualTo(releaseAt);
            assertThat(closeRevisionRecordedAt(old.id())).as("CLOSE 与新事实同一记录时刻").isEqualTo(op);
            assertThat(confirmRevisionRecordedAt(replacement.id())).as("CONFIRM 与新事实同一记录时刻")
                    .isEqualTo(op);

            Instant validAt = Instant.now().plusSeconds(3600);
            assertThat(factService.current(categoryId, subject, "值班电话", validAt,
                    op.minusMillis(1)).valueText()).as("操作前视角看旧值").isEqualTo("13800000001");
            assertThat(factService.current(categoryId, subject, "值班电话", validAt,
                    op).valueText()).as("操作时刻新事实已记录，同时旧区间关闭").isEqualTo("13900000001");
        }
    }

    @Test
    void confirmCandidate_keepsCreationTime_butConfirmationAndCloseUseOperationTime() throws Exception {
        UUID memoId = seedMemo();
        String subject = "候选基准-" + UUID.randomUUID().toString().substring(0, 8);
        MemoFact old = factService.create(memoId, subject, "值班电话", "PHONE", "13800000002",
                Instant.now().minusSeconds(3600), null, 0, null, "旧证据", true);
        MemoFact candidate = factService.create(memoId, subject, "值班电话", "PHONE", "13900000002",
                Instant.now().minusSeconds(30), null, 0, null, "候选证据", false);

        UUID categoryId = categoryOf(memoId);
        try (Connection lockConnection = dataSource.getConnection()) {
            lockCategory(lockConnection, categoryId);
            MemoFact confirmed;
            Instant op;
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<MemoFact> future = pool.submit(() -> factService.confirm(memoId, candidate.id()));
                Thread.sleep(300);
                assertThat(future.isDone()).as("应被类别锁挡住").isFalse();
                unlockCategory(lockConnection, categoryId);
                confirmed = future.get(15, TimeUnit.SECONDS);
                op = confirmRevisionRecordedAt(candidate.id());
            } finally {
                pool.shutdownNow();
            }

            assertThat(confirmed.recordedAt()).as("候选保留自己的创建时刻")
                    .isEqualTo(candidate.recordedAt());
            assertThat(closeRevisionRecordedAt(old.id())).as("关闭旧区间用操作时刻").isEqualTo(op);
            assertThat(op).isAfter(candidate.recordedAt());

            Instant validAt = Instant.now().plusSeconds(3600);
            assertThat(factService.current(categoryId, subject, "值班电话", validAt,
                    candidate.recordedAt().plusMillis(1)).valueText()).as("确认前视角仍是旧值")
                    .isEqualTo("13800000002");
            assertThat(factService.current(categoryId, subject, "值班电话", validAt, op).valueText())
                    .as("确认时刻起新值").isEqualTo("13900000002");
        }
    }

    private Instant closeRevisionRecordedAt(UUID factId) {
        return jdbcClient.sql("""
                        SELECT recorded_at FROM kb_memo_fact_revision
                        WHERE fact_id = :id AND action = 'CLOSE' ORDER BY revision_no DESC LIMIT 1
                        """)
                .param("id", factId)
                .query(java.time.OffsetDateTime.class)
                .single()
                .toInstant();
    }

    private Instant confirmRevisionRecordedAt(UUID factId) {
        return jdbcClient.sql("""
                        SELECT recorded_at FROM kb_memo_fact_revision
                        WHERE fact_id = :id AND action = 'CONFIRM' ORDER BY revision_no DESC LIMIT 1
                        """)
                .param("id", factId)
                .query(java.time.OffsetDateTime.class)
                .single()
                .toInstant();
    }

    private Instant databaseNow() {
        return jdbcClient.sql("SELECT clock_timestamp()")
                .query((rs, rowNum) -> rs.getObject(1, java.time.OffsetDateTime.class).toInstant())
                .single();
    }

    private UUID categoryOf(UUID memoId) {
        return jdbcClient.sql("SELECT category_id FROM kb_document WHERE id = :id")
                .param("id", memoId)
                .query(UUID.class)
                .single();
    }

    private static void lockCategory(Connection connection, UUID categoryId) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT pg_advisory_lock(hashtextextended(CAST(? AS text), 0))")) {
            statement.setString(1, categoryId.toString());
            statement.execute();
        }
    }

    private static void unlockCategory(Connection connection, UUID categoryId) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT pg_advisory_unlock(hashtextextended(CAST(? AS text), 0))")) {
            statement.setString(1, categoryId.toString());
            statement.execute();
        }
    }

    /** 直插一条 READY 备忘（不经接口，避免后台入库干扰）。 */
    private UUID seedMemo() {
        UUID categoryId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO kb_category (id, name, description, version) VALUES (:id, :name, null, 0)")
                .param("id", categoryId).param("name", "记录时刻-" + id).update();
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status,
                    published_ingest_revision, ingest_revision, version, published_version)
                VALUES (:id, :categoryId, 'MEMO', '记录时刻备忘', 'READY', 0, 0, 0, 0)
                """).param("id", id).param("categoryId", categoryId).update();
        jdbcClient.sql("INSERT INTO kb_memo (document_id, content) VALUES (:id, '记录时刻备忘')")
                .param("id", id).update();
        return id;
    }
}
