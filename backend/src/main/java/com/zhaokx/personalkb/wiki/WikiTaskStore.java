package com.zhaokx.personalkb.wiki;

import static com.zhaokx.personalkb.wiki.WikiRows.TASK;
import static com.zhaokx.personalkb.wiki.WikiRows.first;
import static com.zhaokx.personalkb.wiki.WikiRows.uuid;

import com.zhaokx.personalkb.wiki.WikiTypes.Claim;
import com.zhaokx.personalkb.wiki.WikiTypes.Compilation;
import com.zhaokx.personalkb.wiki.WikiTypes.Task;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class WikiTaskStore {

    private final JdbcTemplate jdbc;

    WikiTaskStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Task enqueue(UUID documentId) {
        List<UUID> ready = jdbc.query("""
                SELECT id FROM kb_document WHERE id = ? AND alias_of IS NULL AND status = 'READY' AND source_type <> 'MEMO'
                FOR SHARE
                """, (rs, n) -> uuid(rs, "id"), documentId);
        if (ready.isEmpty()) {
            return null;
        }
        jdbc.update("""
                INSERT INTO wiki_task(category_id, document_id, ingest_revision)
                SELECT d.category_id, d.id, d.published_ingest_revision
                FROM kb_document d
                JOIN wiki_policy p ON p.category_id = d.category_id AND p.enabled
                WHERE d.id = ? AND d.alias_of IS NULL AND d.source_type <> 'MEMO' AND d.status = 'READY'
                ON CONFLICT (document_id, ingest_revision) DO UPDATE SET automatic = false
                WHERE wiki_task.automatic AND wiki_task.state = 'PENDING'
                """, documentId);
        return first(jdbc.query("""
                SELECT t.* FROM wiki_task t JOIN kb_document d ON d.id = t.document_id
                JOIN wiki_policy p ON p.category_id = t.category_id AND p.enabled
                WHERE t.document_id = ? AND t.ingest_revision = d.published_ingest_revision
                AND d.source_type <> 'MEMO' AND d.status = 'READY'
                """, TASK, documentId));
    }

    List<Task> list(UUID categoryId) {
        return jdbc.query("SELECT * FROM wiki_task WHERE category_id = ? ORDER BY created_at DESC LIMIT 150",
                TASK, categoryId);
    }

    Task retry(UUID id) {
        return first(jdbc.query("""
                UPDATE wiki_task t SET state = 'PENDING', attempts = 0, try_after = now(), updated_at = now(),
                    error_message = NULL, automatic = false FROM wiki_policy p
                WHERE t.id = ? AND t.state = 'FAILED' AND p.category_id = t.category_id AND p.enabled
                RETURNING t.*
                """, TASK, id));
    }

    @Transactional
    public Claim claim(boolean automaticEnabled) {
        jdbc.update("""
                UPDATE wiki_task SET state = 'FAILED', lease = NULL, expires_at = NULL, updated_at = now(),
                    error_message = '编译租约已过期，已用尽自动重试'
                WHERE state = 'RUNNING' AND expires_at < now() AND attempts >= 3
                """);
        return first(jdbc.query("""
                WITH next_task AS (
                    SELECT t.id FROM wiki_task t
                    JOIN wiki_policy p ON p.category_id = t.category_id AND p.enabled
                    JOIN kb_document d ON d.id = t.document_id AND d.status = 'READY'
                        AND d.published_ingest_revision = t.ingest_revision AND d.source_type <> 'MEMO'
                    WHERE (NOT t.automatic OR (p.auto_compile AND ?))
                      AND ((t.state = 'PENDING' AND t.try_after <= now())
                       OR (t.state = 'RUNNING' AND t.expires_at < now() AND t.attempts < 3))
                    ORDER BY t.try_after, t.id
                    LIMIT 1 FOR UPDATE OF t SKIP LOCKED
                )
                UPDATE wiki_task t SET state = 'RUNNING', attempts = attempts + 1,
                    lease = gen_random_uuid(), expires_at = now() + interval '3 minutes', updated_at = now()
                FROM next_task WHERE t.id = next_task.id RETURNING t.*
                """, (rs, index) -> new Claim(TASK.mapRow(rs, index), uuid(rs, "lease")), automaticEnabled));
    }

    boolean heartbeat(Claim claim) {
        return jdbc.update("""
                UPDATE wiki_task t SET expires_at = now() + interval '3 minutes'
                FROM wiki_policy p WHERE t.id = ? AND t.lease = ? AND t.state = 'RUNNING'
                  AND t.expires_at > now() AND p.category_id = t.category_id AND p.enabled
                """, claim.task().id(), claim.lease()) == 1;
    }

    boolean lockSource(Claim claim) {
        return !jdbc.query("""
                SELECT d.id
                FROM kb_document d JOIN wiki_policy p ON p.category_id = d.category_id AND p.enabled
                WHERE d.id = ? AND d.status = 'READY' AND d.source_type <> 'MEMO'
                  AND d.published_ingest_revision = ? AND d.category_id = ?
                FOR SHARE OF d
                """, (rs, n) -> uuid(rs, "id"), claim.task().documentId(), claim.task().ingestRevision(),
                claim.task().categoryId()).isEmpty();
    }

    boolean complete(Claim claim, Compilation result) {
        return jdbc.update("""
                UPDATE wiki_task SET state = 'DONE', lease = NULL, expires_at = NULL, updated_at = now(),
                    error_message = NULL, model = ?, prompt_tokens = ?, completion_tokens = ?
                WHERE id = ? AND lease = ? AND state = 'RUNNING' AND expires_at > now()
                """, result.model(), result.promptTokens(), result.completionTokens(), claim.task().id(),
                claim.lease()) == 1;
    }

    void fail(Claim claim, String reason) {
        jdbc.update("""
                UPDATE wiki_task SET state = CASE WHEN attempts >= 3 THEN 'FAILED' ELSE 'PENDING' END,
                    try_after = now() + (10 * attempts) * interval '1 second',
                    lease = NULL, expires_at = NULL, updated_at = now(), error_message = ?
                WHERE id = ? AND lease = ? AND state = 'RUNNING'
                """, reason, claim.task().id(), claim.lease());
    }
}
