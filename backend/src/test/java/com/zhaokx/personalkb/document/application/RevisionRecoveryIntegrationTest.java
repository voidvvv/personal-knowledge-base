package com.zhaokx.personalkb.document.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.config.IngestProperties;
import com.zhaokx.personalkb.document.application.FileRevisionService.Base;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.infrastructure.JdbcDocumentRepository;
import com.zhaokx.personalkb.document.infrastructure.storage.LocalFileStorage;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

@TestPropertySource(properties = {"app.revisions.enabled=true", "app.revisions.dispatch-delay=3600000",
        "app.revisions.vector-version=mock-v1", "app.zhipu.embedding-model=mock-embedding"})
class RevisionRecoveryIntegrationTest extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private FileRevisionService service;
    @Autowired private PostgreSQLContainer db;
    @Autowired private AutowireCapableBeanFactory factory;
    @MockitoSpyBean private FileStorage storage;
    private final UUID doc = UUID.randomUUID();
    private final UUID library = UUID.randomUUID();
    private final String old = doc + ".txt";
    private final Base base = new Base(doc, library, 1, 0, UUID.randomUUID());

    @Autowired private com.zhaokx.personalkb.document.domain.ChunkRepository chunks;

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private com.zhaokx.personalkb.llm.EmbeddingGateway model;

    @Autowired private DocumentUploadService uploads;

    @Test
    void concurrentLegacyRetransmissionStoresAndEmbedsExactlyOnce() throws Exception {
        var file = new DocumentUploadService.UploadFile("first.txt", "one synthetic block".getBytes());
        var gate = new java.util.concurrent.CyclicBarrier(2);
        org.mockito.Mockito.clearInvocations(storage, model);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<UUID> submit = () -> {
                gate.await(5, TimeUnit.SECONDS);
                return uploads.upload(library, List.of(file)).getFirst().documentId();
            };
            var first = pool.submit(submit);
            var other = pool.submit(submit);
            UUID id = first.get(10, TimeUnit.SECONDS);
            assertThat(id).isNotNull().isEqualTo(other.get(10, TimeUnit.SECONDS));
            org.awaitility.Awaitility.await().atMost(15, TimeUnit.SECONDS).until(() -> "READY".equals(
                    jdbc.queryForObject("SELECT status FROM kb_document WHERE id=?", String.class, id)));
            assertThat(uploads.upload(library, List.of(file)).getFirst().unchanged()).isTrue();
            org.mockito.Mockito.verify(storage).store(anyString(), any(byte[].class));
            org.mockito.Mockito.verify(model).embed(org.mockito.ArgumentMatchers.anyList());
        }
    }

    @Test
    void emptyCandidateRetainsPreviousSnapshot() {
        assertThatThrownBy(() -> service.replace(base, "empty.txt", "    ".getBytes())).isInstanceOf(ApiException.class);
        assertThat(service.download(doc, library, 1)).isEqualTo("Original manual".getBytes());
        assertThat(service.history(doc, library)).hasSize(1);
    }

    @Test
    void invalidCandidateVectorsNeverPublish() throws Exception {
        var current = service.history(doc, library).getFirst();
        for (int size : List.of(1, 1024)) {
            var bad = new double[size];
            bad[0] = size == 1 ? 1 : Double.NaN;
            org.mockito.Mockito.doReturn(new com.zhaokx.personalkb.llm.EmbeddingBatch(List.of(bad), "mock-embedding", size))
                    .when(model).embed(org.mockito.ArgumentMatchers.anyList());
            var request = new com.zhaokx.personalkb.document.application.FileRevisionService.Base(
                    doc, library, 1, current.generation(), UUID.randomUUID());
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.replace(request, "manual.txt", "bad".getBytes()))
                    .isInstanceOf(com.zhaokx.personalkb.common.api.ApiException.class);
            assertThat(service.history(doc, library)).containsExactly(current);
        }
    }

    @Test
    void reuseRequiresSamePipelineAndPreservesCurrentText() throws Exception {
        String prefix = "unchanged ".repeat(240);
        var embedded = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(call -> {
            embedded.addAndGet(((List<?>) call.getArgument(0)).size());
            return call.callRealMethod();
        }).when(model).embed(org.mockito.ArgumentMatchers.anyList());
        double[] expected = null;
        for (int revision = 1; revision <= 3; revision++) {
            var current = service.history(doc, library).getFirst();
            var base = new com.zhaokx.personalkb.document.application.FileRevisionService.Base(
                    doc, library, revision, current.generation(), UUID.randomUUID());
            if (revision == 3) {
                jdbc.update("UPDATE kb_file_revision SET vector_pipeline = 'other' WHERE document_id = ? AND revision = 3", doc);
            }
            embedded.set(0);
            var result = service.replace(base, "manual.txt",
                    (prefix + "END-" + revision).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertThat(result.revision()).isEqualTo(revision + 1);
            int reused = jdbc.queryForObject("SELECT reused_chunks FROM kb_file_revision WHERE document_id = ? AND revision = ?",
                    Integer.class, doc, revision + 1);
            if (revision == 2) {
                assertThat(reused).isPositive();
            } else {
                assertThat(reused).isZero();
            }
            var currentChunks = chunks.findByDocument(doc, null, 0, 100);
            assertThat(embedded.get()).isEqualTo(currentChunks.size() - reused);
            assertThat(currentChunks.getLast().content()).endsWith("END-" + revision);
            double[] first = chunks.loadVector(currentChunks.getFirst().id()).orElseThrow();
            if (expected == null) {
                expected = first;
            }
            assertThat(first).containsExactly(expected);
            var now = java.time.Instant.now();
            var query = new com.zhaokx.personalkb.document.domain.ChunkRepository.RetrievalQuery(
                    List.of(library), expected, 1, -1, -1, null, now, now, null, null, 1);
            assertThat(chunks.searchRelevant(query)).singleElement().satisfies(hit ->
                    assertThat(hit.chunk().content()).isEqualTo(currentChunks.getFirst().content()));
        }
    }

    @Test
    void sameBytesColdAndWarmProduceIdenticalAllVectors() {
        var inputs = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(call -> {
            inputs.addAndGet(((List<?>) call.getArgument(0)).size());
            return call.callRealMethod();
        }).when(model).embed(org.mockito.ArgumentMatchers.anyList());
        String prefix = "unchanged ".repeat(260);
        byte[] target = (prefix + "new tail").getBytes();
        service.replace(base, "manual.txt", (prefix + "old tail").getBytes());
        inputs.set(0);
        service.replace(new Base(doc, library, 2, 1, UUID.randomUUID()), "manual.txt", target);
        int warm = inputs.get();
        var expected = vectors();
        service.replace(new Base(doc, library, 3, 2, UUID.randomUUID()), "manual.txt", (prefix + "old tail").getBytes());
        jdbc.update("UPDATE kb_file_revision SET vector_pipeline = NULL WHERE document_id = ? AND revision = 4", doc);
        inputs.set(0);
        service.replace(new Base(doc, library, 4, 3, UUID.randomUUID()), "manual.txt", target);
        assertThat(vectors()).containsExactlyElementsOf(expected);
        assertThat(inputs.get()).isEqualTo(expected.size()).isGreaterThan(warm);
    }

    private List<String> vectors() {
        return jdbc.queryForList("""
                SELECT json_build_array(chunk_index, heading_path, content, embedding_model, embedding::text)::text
                FROM kb_chunk WHERE document_id = ? ORDER BY chunk_index
                """, String.class, doc);
    }

    @BeforeEach
    void seed() {
        byte[] bytes = "Original manual".getBytes();
        storage.store(old, bytes);
        jdbc.update("INSERT INTO kb_category(id,name) VALUES (?,?)", library, library.toString());
        jdbc.update("""
                INSERT INTO kb_document(id, category_id, source_type, title, status, file_name, storage_key, content_sha256)
                VALUES (?, ?, 'UPLOAD', 'manual', 'READY', 'manual.txt', ?, ?)
                """, doc, library, old, DocumentUploadService.sha256Hex(bytes));
    }

    @Test
    void killAfterPutThenRaceTwoDispatchers() throws Exception {
        assertThat(db.getHost()).isIn("localhost", "127.0.0.1");
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), getClass().getName(), doc.toString(), library.toString());
        builder.environment().put("ISOLATED_URL", db.getJdbcUrl());
        builder.environment().put("ISOLATED_USER", db.getUsername());
        builder.environment().put("ISOLATED_PASSWORD", db.getPassword());
        var child = builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            org.awaitility.Awaitility.await().atMost(30, TimeUnit.SECONDS).until(() -> !child.isAlive() || Boolean.TRUE.equals(
                    jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM kb_file_attempt WHERE document_id=? AND payload_ready)",
                            Boolean.class, doc)));
            assertThat(child.isAlive()).isTrue();
        } finally {
            child.destroyForcibly();
            assertThat(child.waitFor(10, TimeUnit.SECONDS)).isTrue();
        }
        expire();
        race();
        assertThat(service.history(doc, library)).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT claims FROM kb_file_attempt WHERE document_id=?", Integer.class, doc)).isEqualTo(2);
        assertThat(service.download(doc, library, 1)).isEqualTo("Original manual".getBytes());
        assertThat(service.download(doc, library, 2)).isEqualTo("Recovered manual".getBytes());
    }

    // A real writer blocks on its first baseline GET, after the PUT acknowledgement was committed.
    public static void main(String[] args) {
        var ds = new DriverManagerDataSource(System.getenv("ISOLATED_URL"), System.getenv("ISOLATED_USER"),
                System.getenv("ISOLATED_PASSWORD"));
        var files = new LocalFileStorage(Path.of("target/test-uploads")) {
            @Override
            public byte[] read(String key) {
                java.util.concurrent.locks.LockSupport.park();
                throw new IllegalStateException();
            }
        };
        var worker = new FileRevisionService(new JdbcTemplate(ds), new TransactionTemplate(new DataSourceTransactionManager(ds)),
                new JdbcDocumentRepository(JdbcClient.create(ds)), null, null, files,
                new FileValidator(new IngestProperties(5, 1, 1, 1000)), null, "");
        ReflectionTestUtils.setField(worker, "enabled", true);
        ReflectionTestUtils.setField(worker, "categories", List.of());
        worker.replace(new Base(UUID.fromString(args[0]), UUID.fromString(args[1]), 1, 0, UUID.randomUUID()),
                "manual.txt", "Recovered manual".getBytes());
    }

    private void expire() {
        jdbc.update("UPDATE kb_file_attempt SET expires_at=now()-interval '1 second' WHERE document_id=?", doc);
    }

    private void race() throws Exception {
        var peer = factory.createBean(FileRevisionService.class);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var contender = pool.submit(peer::dispatch);
            service.dispatch();
            contender.get(30, TimeUnit.SECONDS);
        } finally {
            factory.destroyBean(peer);
        }
    }

    @Test
    void deferredSurvivesPauseAndOldClientReplay() throws Exception {
        byte[] bytes = "queued bytes".getBytes();
        assertThat(service.replace(base, "manual.txt", bytes, true).state()).isEqualTo("BUILDING");
        jdbc.update("UPDATE kb_revision_control SET paused=true");
        try {
            service.dispatch();
            assertThat(service.pending(doc, library)).hasSize(1);
            assertThat(service.history(doc, library)).hasSize(1);
        } finally {
            jdbc.update("UPDATE kb_revision_control SET paused=false");
        }
        race();
        assertThat(service.replace(base, "manual.txt", bytes).state()).isEqualTo("PUBLISHED");
        assertThat(service.download(doc, library, 2)).isEqualTo(bytes);
        assertThat(service.history(doc, library)).hasSize(2);
    }

    @Test
    void expiredWriterCannotFailOrRepublishSuccessor() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            release.await(20, TimeUnit.SECONDS);
            return invocation.callRealMethod();
        }).doCallRealMethod().when(storage).read(old);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var late = pool.submit(() -> service.replace(base, "manual.txt", "another text".getBytes()));
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            expire();
            race();
            release.countDown();
            assertThatThrownBy(late::get).hasCauseInstanceOf(ApiException.class);
        }
        assertThat(service.history(doc, library)).hasSize(2);
        assertThat(service.download(doc, library, 2)).isEqualTo("another text".getBytes());
        assertThat(jdbc.queryForObject("SELECT state FROM kb_file_attempt WHERE document_id=?", String.class, doc))
                .isEqualTo("PUBLISHED");
    }

    @Test
    void missingDeferredObjectStopsAfterThreeClaims() {
        service.replace(base, "manual.txt", "missing".getBytes(), true);
        String key = jdbc.queryForObject("SELECT storage_key FROM kb_file_attempt WHERE document_id=?", String.class, doc);
        storage.delete(key);
        for (int attempt = 1; attempt <= 3; attempt++) {
            service.dispatch();
            assertThat(jdbc.queryForObject("SELECT claims FROM kb_file_attempt WHERE document_id=?", Integer.class, doc))
                    .isEqualTo(attempt);
            expire();
            service.recover();
        }
        assertThat(service.pending(doc, library)).isEmpty();
        assertThat(service.replace(base, "manual.txt", "missing".getBytes()).state()).isEqualTo("FAILED");
        assertThat(service.download(doc, library, 1)).isEqualTo("Original manual".getBytes());
    }

    @Test
    void failedPublicationRollsBackAndAllowsFreshOperation() {
        jdbc.execute("ALTER TABLE kb_file_revision ADD CONSTRAINT synthetic_failure CHECK (revision < 2) NOT VALID");
        try {
            assertThatThrownBy(() -> service.replace(base, "manual.txt", "failed text".getBytes())).isInstanceOf(ApiException.class);
            assertThat(service.history(doc, library)).hasSize(1);
            assertThat(service.download(doc, library, 1)).isEqualTo("Original manual".getBytes());
        } finally {
            jdbc.execute("ALTER TABLE kb_file_revision DROP CONSTRAINT synthetic_failure");
        }
        var retry = new Base(doc, library, 1, 0, UUID.randomUUID());
        assertThat(service.replace(retry, "manual.txt", "failed text".getBytes()).revision()).isEqualTo(2);
    }

    @Test
    void timeoutAfterPutAndFailedDeleteRetainCleanup() {
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException(new java.net.SocketTimeoutException("synthetic PUT acknowledgement lost"));
        }).when(storage).store(anyString(), any(byte[].class));
        assertThatThrownBy(() -> service.replace(base, "manual.txt", "new text".getBytes())).isInstanceOf(ApiException.class);
        String key = jdbc.queryForObject("SELECT storage_key FROM kb_file_attempt WHERE document_id=?", String.class, doc);
        doThrow(new IllegalStateException()).doCallRealMethod().when(storage).delete(key);
        for (int i = 0; i < 2; i++) {
            jdbc.update("UPDATE kb_file_cleanup SET not_before=now() WHERE storage_key=?", key);
            service.recover();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM kb_file_cleanup WHERE storage_key=?", Integer.class, key))
                    .isEqualTo(1 - i);
        }
        assertThat(service.download(doc, library, 1)).isEqualTo("Original manual".getBytes());
    }

    @Test
    void cancelFencesLateWorkerAndPauseBlocksNewWrites() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            release.await(20, TimeUnit.SECONDS);
            return invocation.callRealMethod();
        }).when(storage).read(old);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var late = pool.submit(() -> service.replace(base, "manual.txt", "another text".getBytes()));
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(service.pending(doc, library)).hasSize(1);
            assertThatThrownBy(() -> service.cancel(doc, UUID.randomUUID(), base.request())).isInstanceOf(ApiException.class);
            service.cancel(doc, library, base.request());
            release.countDown();
            assertThatThrownBy(late::get).hasCauseInstanceOf(ApiException.class);
        }
        assertThat(service.replace(base, "manual.txt", "another text".getBytes()).state()).isEqualTo("CANCELLED");
        jdbc.update("UPDATE kb_revision_control SET paused=true");
        try {
            var next = new Base(doc, library, 1, 0, UUID.randomUUID());
            assertThatThrownBy(() -> service.replace(next, "manual.txt", "new".getBytes())).isInstanceOf(ApiException.class);
            assertThat(service.history(doc, library)).hasSize(1);
        } finally {
            jdbc.update("UPDATE kb_revision_control SET paused=false");
        }
    }
}
