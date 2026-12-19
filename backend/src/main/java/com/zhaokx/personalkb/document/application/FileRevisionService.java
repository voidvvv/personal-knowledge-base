package com.zhaokx.personalkb.document.application;

import static com.zhaokx.personalkb.document.application.DocumentUploadService.sha256Hex;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.application.DocumentProcessingService.Prepared;
import com.zhaokx.personalkb.document.application.FileValidator.ValidatedFile;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import com.zhaokx.personalkb.document.domain.ChunkDraft;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.DocumentTextRepository;
import com.zhaokx.personalkb.document.domain.FileStorage;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** No candidate bytes, metadata or chunks are exposed through the current document before commit. */
@Service
public class FileRevisionService {
    public record Base(UUID document, UUID category, int revision, int generation, UUID request) {}
    public record Result(UUID documentId, int revision, String state) {}
    public record Snapshot(int revision, int generation, String fileName, long size, String digest, boolean current) {}
    private record Job(Base base, ValidatedFile file, String digest, String key, int size, UUID lease) {}
    private record Owner(int revision, int generation, String digest, String status) {}
    private record Stored(String name, String key, String digest) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final DocumentRepository documents;
    private final DocumentTextRepository texts;
    private final ChunkRepository chunks;
    private final FileStorage storage;
    private final FileValidator validator;
    private final DocumentProcessingService processing;
    private final String pinnedVersion;

    @org.springframework.beans.factory.annotation.Value("${app.revisions.enabled:false}")
    private boolean enabled;
    @org.springframework.beans.factory.annotation.Value("${app.revisions.categories:}")
    private List<UUID> categories;

    private boolean allowed(UUID category) {
        return enabled && (categories.isEmpty() || categories.contains(category));
    }

    private void checkGate(UUID category) {
        if (!allowed(category) || !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT NOT paused FROM kb_revision_control WHERE singleton FOR SHARE", Boolean.class))) {
            throw conflict();
        }
    }

    private Result process(Job job) {
        Base b = job.base();
        renew(job);
        Document doc = documents.findById(b.document()).orElseThrow(FileRevisionService::missing);
        checkedRead(stored(b.document(), b.category(), b.revision()));
        byte[] bytes = checkedRead(new Stored(job.file().fileName(), job.key(), job.digest()));
        var prepared = processing.prepareRevision(doc, bytes, job.file().extension(), Math.addExact(b.generation(), 1),
                () -> renew(job), reusable(job));
        return tx.execute(status -> publish(job, prepared));
    }

    public record Pending(UUID operation, int baseline) {}

    public List<Pending> pending(UUID id, UUID category) {
        return jdbc.query("""
                SELECT request_id, baseline FROM kb_file_attempt a JOIN kb_document d ON d.id = a.document_id
                WHERE a.document_id = ? AND a.category_id = ? AND d.category_id = a.category_id AND a.state = 'BUILDING'
                """, (rs, n) -> new Pending(rs.getObject(1, UUID.class), rs.getInt(2)), id, category);
    }

    public void cancel(UUID id, UUID category, UUID operation) {
        if (jdbc.update("""
                WITH stopped AS (
                    UPDATE kb_file_attempt a SET state = 'CANCELLED' FROM kb_document d
                    WHERE a.document_id = ? AND a.category_id = ? AND a.request_id = ? AND a.state = 'BUILDING'
                    AND d.id = a.document_id AND d.category_id = a.category_id RETURNING a.storage_key
                ) INSERT INTO kb_file_cleanup(storage_key) SELECT storage_key FROM stopped
                  ON CONFLICT (storage_key) DO UPDATE SET not_before = excluded.not_before
                """, id, category, operation) != 1) {
            throw conflict();
        }
    }


    public FileRevisionService(JdbcTemplate jdbc, TransactionTemplate tx, DocumentRepository documents,
            DocumentTextRepository texts, ChunkRepository chunks, FileStorage storage, FileValidator validator,
            DocumentProcessingService processing,
            @org.springframework.beans.factory.annotation.Value("${app.revisions.vector-version:}") String pinnedVersion) {
        this.pinnedVersion = pinnedVersion;
        this.jdbc = jdbc;
        this.tx = tx;
        this.documents = documents;
        this.texts = texts;
        this.chunks = chunks;
        this.storage = storage;
        this.validator = validator;
        this.processing = processing;
    }

    public List<Snapshot> history(UUID id, UUID category) {
        var history = jdbc.query("""
                SELECT r.revision, CASE WHEN r.revision = d.current_revision THEN d.published_ingest_revision
                    ELSE r.ingest_revision END, r.file_name, r.file_size, r.content_sha256, d.current_revision = r.revision
                FROM kb_file_revision r JOIN kb_document d ON r.document_id = d.id
                WHERE d.id = ? AND d.category_id = ? AND d.source_type = 'UPLOAD' AND d.alias_of IS NULL AND d.status = 'READY'
                ORDER BY r.revision DESC
                """, (rs, n) -> new Snapshot(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getLong(4),
                rs.getString(5), rs.getBoolean(6)), id, category);
        if (history.isEmpty()) {
            throw missing();
        }
        return history;
    }

    public Result replace(Base base, String name, byte[] bytes) {
        return replace(base, name, bytes, false);
    }

    public Result replace(Base base, String name, byte[] bytes, boolean deferred) {
        var file = validator.validate(name, bytes);
        var job = new Job(base, file, sha256Hex(bytes), UUID.randomUUID() + "." + file.extension(), bytes.length, UUID.randomUUID());
        Result prior = tx.execute(status -> reserve(job));
        if (prior != null) {
            return prior;
        }
        try {
            if (storage.store(job.key(), bytes) != bytes.length || jdbc.update("""
                    UPDATE kb_file_attempt SET payload_ready = true,
                        expires_at = CASE WHEN ? THEN now() ELSE expires_at END,
                        claims = CASE WHEN ? THEN 0 ELSE claims END
                    WHERE request_id = ? AND document_id = ? AND lease = ? AND state = 'BUILDING' AND expires_at > now()
                    """, deferred, deferred, base.request(), base.document(), job.lease()) != 1) {
                throw conflict();
            }
            return deferred ? new Result(base.document(), base.revision(), "BUILDING") : process(job);
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(FileRevisionService.class).warn("修订处理失败 document={} request={} type={}",
                    base.document(), base.request(), failure.getClass().getSimpleName());
            tx.executeWithoutResult(status -> fail(job));
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "更新未确认，请刷新当前版本后重试");
        }
    }

    private java.util.Map<ChunkDraft, double[]> reusable(Job job) {
        String signature = processing.pipeline(pinnedVersion, job.file().extension());
        if (signature == null) {
            return java.util.Map.of();
        }
        var vectors = new java.util.HashMap<ChunkDraft, double[]>();
        Base b = job.base();
        jdbc.query("""
                SELECT c.heading_path, c.content, c.embedding::text FROM kb_chunk c JOIN kb_file_revision r
                    ON r.document_id = c.document_id AND r.ingest_revision = c.ingest_revision
                WHERE c.document_id = ? AND c.category_id = ? AND c.ingest_revision = ? AND r.revision = ?
                  AND r.vector_pipeline = ? AND c.embedding_model = ? AND vector_norm(c.embedding) > 0
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            var draft = new ChunkDraft(rs.getString(1), rs.getString(2));
            String raw = rs.getString(3);
            double[] vector = java.util.Arrays.stream(raw.substring(1, raw.length() - 1).split(","))
                    .mapToDouble(Double::parseDouble).toArray();
            if (vector.length == 1024 && java.util.Arrays.stream(vector).allMatch(Double::isFinite)) {
                vectors.put(draft, vector);
            }
        }, b.document(), b.category(), b.generation(), b.revision(), signature, processing.configuredModel());
        return vectors;
    }

    private Owner lock(Base base) {
        documents.lockCategory(base.category());
        return jdbc.query("""
                SELECT current_revision, published_ingest_revision, content_sha256, status FROM kb_document
                WHERE id = ? AND category_id = ? AND source_type = 'UPLOAD' AND alias_of IS NULL
                  AND ingest_revision = published_ingest_revision
                FOR UPDATE
                """, (rs, n) -> new Owner(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getString(4)),
                base.document(), base.category()).stream().findFirst().orElseThrow(FileRevisionService::missing);
    }

    private Result reserve(Job job) {
        Base b = job.base();
        Owner owner = lock(b);
        var replay = jdbc.query("""
                SELECT * FROM kb_file_attempt WHERE document_id = ? AND request_id = ?
                """, (rs, n) -> {
            if (rs.getInt("baseline") != b.revision() || rs.getInt("generation") != b.generation()
                    || !rs.getObject("category_id").equals(b.category()) || !rs.getString("file_name").equals(job.file().fileName())
                    || !rs.getString("content_sha256").equals(job.digest())) {
                throw conflict();
            }
            return new Result(b.document(), rs.getInt("result_revision"), rs.getString("state"));
        }, b.document(), b.request());
        if (!replay.isEmpty()) {
            return replay.getFirst();
        }
        checkGate(b.category());
        verifyBase(b, owner);
        boolean same = job.digest().equals(owner.digest());
        if (jdbc.update("""
                INSERT INTO kb_file_attempt(document_id, request_id, category_id, baseline, generation, file_name,
                    content_sha256, storage_key, state, result_revision, lease)
                VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                """, b.document(), b.request(), b.category(), b.revision(), b.generation(), job.file().fileName(),
                job.digest(), job.key(), same ? "UNCHANGED" : "BUILDING", b.revision(), job.lease()) != 1) {
            throw conflict();
        }
        return same ? new Result(b.document(), b.revision(), "UNCHANGED") : null;
    }

    private void verifyBase(Base base, Owner owner) {
        if (base.revision() != owner.revision() || base.generation() != owner.generation() || !"READY".equals(owner.status())) {
            throw conflict();
        }
    }

    private void renew(Job job) {
        if (jdbc.update("""
                UPDATE kb_file_attempt SET expires_at = now() + interval '15 minutes'
                WHERE document_id = ? AND request_id = ? AND state = 'BUILDING' AND expires_at > clock_timestamp()
                  AND lease = ? AND NOT (SELECT paused FROM kb_revision_control WHERE singleton)
                """, job.base().document(), job.base().request(), job.lease()) != 1) {
            throw conflict();
        }
    }

    private Result publish(Job job, Prepared data) {
        Base b = job.base();
        verifyBase(b, lock(b));
        checkGate(b.category());
        renew(job);
        var first = data.chunks().getFirst();
        int next = Math.addExact(b.revision(), 1);
        int generation = Math.addExact(b.generation(), 1);
        jdbc.update("""
                INSERT INTO kb_file_chunk_archive(id,document_id,revision,ingest_revision,chunk_index,heading_path,content)
                SELECT id, document_id, ?, ingest_revision, chunk_index, heading_path, content
                FROM kb_chunk WHERE document_id = ? AND ingest_revision = ?
                """, b.revision(), b.document(), b.generation());
        jdbc.update("""
                INSERT INTO kb_file_revision(document_id, revision, parent, storage_key, file_name, file_size,
                    content_sha256, mime_type, ingest_revision, initial_status, vector_pipeline, reused_chunks)
                VALUES (?,?,?,?,?,?,?,?,?,'READY',?,?)
                """, b.document(), next, b.revision(), job.key(), job.file().fileName(), job.size(), job.digest(),
                job.file().detectedMimeType(), generation, processing.pipeline(pinnedVersion, job.file().extension()),
                data.reused());
        texts.upsert(b.document(), data.text());
        chunks.deleteByDocument(b.document());
        chunks.insertAll(data.chunks());
        String name = job.file().fileName();
        String title = name.lastIndexOf('.') > 0 ? name.substring(0, name.lastIndexOf('.')) : name;
        if (jdbc.update("""
                UPDATE kb_document SET current_revision = ?, storage_key = ?, file_name = ?, file_extension = ?,
                    file_size = ?, content_sha256 = ?, mime_type = ?, title = ?, published_title = ?,
                    char_count = ?, chunk_count = ?, embedding_model = ?, embedding_dimensions = ?,
                    version = version + 1, published_version = version + 1, updated_at = now(), processed_at = now(),
                    ingest_revision = ?, published_ingest_revision = ?
                WHERE id = ? AND current_revision = ? AND published_ingest_revision = ?
                """, next, job.key(), name, job.file().extension(), job.size(), job.digest(), job.file().detectedMimeType(),
                title, title, data.text().length(), data.chunks().size(), first.embeddingModel(), first.embedding().length,
                generation, generation, b.document(), b.revision(), b.generation()) != 1) {
            throw conflict();
        }
        jdbc.update("UPDATE kb_file_attempt SET state = 'PUBLISHED', result_revision = ? WHERE document_id = ? AND request_id = ?",
                next, b.document(), b.request());
        return new Result(b.document(), next, "PUBLISHED");
    }

    public record Difference(int index, String before, String after) {}

    public List<Difference> compare(UUID id, UUID category, int revision, int baseline) {
        if (revision <= 0 || revision >= baseline || history(id, category).getFirst().revision() != baseline) {
            throw conflict();
        }
        return jdbc.query("""
                WITH owner AS (SELECT id FROM kb_document WHERE id = ? AND category_id = ?
                   AND alias_of IS NULL AND source_type = 'UPLOAD' AND current_revision = ? AND status = 'READY'
                   AND EXISTS(SELECT 1 FROM kb_file_revision WHERE document_id = ? AND revision = ?)),
                old AS (SELECT chunk_index,content FROM kb_file_chunk_archive
                        WHERE document_id IN (SELECT id FROM owner) AND revision = ?),
                live AS (SELECT chunk_index,content FROM kb_chunk WHERE document_id IN (SELECT id FROM owner))
                SELECT coalesce(old.chunk_index,live.chunk_index),old.content,live.content
                FROM old FULL JOIN live USING (chunk_index)
                WHERE old.content IS DISTINCT FROM live.content ORDER BY 1
                """, (rs, n) -> new Difference(rs.getInt(1), rs.getString(2), rs.getString(3)),
                id, category, baseline, id, revision, revision);
    }

    public Result restore(Base base, int revision) {
        Stored stored = stored(base.document(), base.category(), revision);
        return replace(base, stored.name(), checkedRead(stored));
    }

    public byte[] download(UUID id, UUID category, int revision) {
        Stored source = stored(id, category, revision);
        byte[] bytes = checkedRead(source);
        if (!source.equals(stored(id, category, revision))) {
            throw missing();
        }
        return bytes;
    }

    private Stored stored(UUID id, UUID category, int revision) {
        return jdbc.query("""
                SELECT r.file_name, r.storage_key, r.content_sha256 FROM kb_file_revision r
                JOIN kb_document d ON r.document_id = d.id WHERE d.id = ? AND d.category_id = ?
                  AND d.status = 'READY' AND d.source_type = 'UPLOAD' AND d.alias_of IS NULL
                  AND r.revision = ? AND r.storage_key IS NOT NULL
                """, (rs, n) -> new Stored(rs.getString(1), rs.getString(2), rs.getString(3)),
                id, category, revision).stream().findFirst().orElseThrow(FileRevisionService::missing);
    }

    private byte[] checkedRead(Stored source) {
        byte[] bytes = storage.read(source.key());
        if (!sha256Hex(bytes).equals(source.digest())) {
            throw conflict();
        }
        return bytes;
    }

    private void fail(Job job) {
        jdbc.update("""
                UPDATE kb_file_attempt SET state = 'FAILED' WHERE document_id = ? AND request_id = ?
                    AND state = 'BUILDING' AND lease = ?
                """, job.base().document(), job.base().request(), job.lease());
        // A late PUT can return after cancellation and after the first cleanup ran.
        jdbc.update("""
                INSERT INTO kb_file_cleanup(storage_key) SELECT CAST(? AS text)
                WHERE NOT EXISTS (SELECT 1 FROM kb_file_attempt WHERE storage_key = ? AND state IN ('BUILDING','PUBLISHED'))
                ON CONFLICT DO NOTHING
                """, job.key(), job.key());
    }

    private record Claim(Base base, String name, String digest, String key, UUID lease) {}

    @Scheduled(fixedDelayString = "${app.revisions.dispatch-delay:10000}", initialDelayString = "${app.revisions.dispatch-delay:10000}")
    public void dispatch() {
        if (!enabled) {
            return;
        }
        var candidates = jdbc.query("""
                SELECT * FROM kb_file_attempt WHERE state = 'BUILDING' AND payload_ready AND expires_at <= now()
                  AND claims < 3 AND NOT (SELECT paused FROM kb_revision_control WHERE singleton)
                ORDER BY expires_at
                """, (rs, n) -> new Claim(new Base(rs.getObject("document_id", UUID.class), rs.getObject("category_id", UUID.class),
                rs.getInt("baseline"), rs.getInt("generation"), rs.getObject("request_id", UUID.class)),
                rs.getString("file_name"), rs.getString("content_sha256"), rs.getString("storage_key"), UUID.randomUUID()));
        candidates.stream().filter(c -> allowed(c.base().category())).limit(10).forEach(this::resume);
    }

    private void resume(Claim claim) {
        Base b = claim.base();
        if (jdbc.update("""
                UPDATE kb_file_attempt SET lease = ?, claims = claims + 1, expires_at = now() + interval '15 minutes'
                WHERE document_id = ? AND request_id = ? AND state = 'BUILDING' AND expires_at <= now()
                  AND payload_ready AND claims < 3 AND NOT (SELECT paused FROM kb_revision_control WHERE singleton)
                """, claim.lease(), b.document(), b.request()) != 1) {
            return;
        }
        try {
            byte[] bytes = checkedRead(new Stored(claim.name(), claim.key(), claim.digest()));
            var file = validator.validate(claim.name(), bytes);
            process(new Job(b, file, claim.digest(), claim.key(), bytes.length, claim.lease()));
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(FileRevisionService.class).warn("候选接手失败 request={} type={}",
                    b.request(), failure.getClass().getSimpleName());
            // Leave the lease to expire for bounded retries. Never mark another claimant's work failed.
        }
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public void recover() {
        jdbc.update("""
                WITH failed AS (
                    UPDATE kb_file_attempt SET state = 'FAILED' WHERE state = 'BUILDING' AND expires_at <= now()
                      AND (NOT payload_ready OR claims >= 3)
                    RETURNING storage_key
                ) INSERT INTO kb_file_cleanup(storage_key) SELECT storage_key FROM failed ON CONFLICT DO NOTHING
                """);
        for (String key : jdbc.queryForList("""
                WITH due AS (
                SELECT storage_key FROM kb_file_cleanup c WHERE not_before <= now()
                AND NOT EXISTS (SELECT 1 FROM kb_document d WHERE d.storage_key = c.storage_key)
                AND NOT EXISTS (SELECT 1 FROM kb_file_revision r WHERE r.storage_key = c.storage_key)
                AND NOT EXISTS (SELECT 1 FROM kb_memo_image i WHERE i.storage_key = c.storage_key)
                AND NOT EXISTS (SELECT 1 FROM kb_file_attempt a WHERE a.storage_key = c.storage_key AND a.state = 'BUILDING')
                ORDER BY c.not_before, c.storage_key LIMIT 100 FOR UPDATE SKIP LOCKED
                )
                UPDATE kb_file_cleanup c SET not_before = now() + interval '1 hour'
                FROM due WHERE c.storage_key = due.storage_key RETURNING c.storage_key
                """, String.class)) {
            try {
                storage.delete(key);
                jdbc.update("DELETE FROM kb_file_cleanup WHERE storage_key = ?", key);
            } catch (RuntimeException ex) {
                org.slf4j.LoggerFactory.getLogger(FileRevisionService.class).warn("修订对象清理失败，一小时后重试 type={}",
                        ex.getClass().getSimpleName());
            }
        }
    }

    private static ApiException conflict() {
        return new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "更新基线已变化或存在其他更新，请刷新");
    }

    private static ApiException missing() {
        return new ApiException(ErrorCode.NOT_FOUND, "当前知识库内没有可用修订");
    }
}
