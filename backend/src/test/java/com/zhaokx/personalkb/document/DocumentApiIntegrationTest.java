package com.zhaokx.personalkb.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.document.application.IngestionWorker;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.support.SampleFiles;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 13.4 验收 1/2/3 + 7.5 端点契约 + 12.5.2 入库全链路（mock 向量网关）。
 * 覆盖：六种格式上传到 READY、切片与向量、失败场景拒收、同名重复上传、
 * 状态机约束、巡检恢复不重复切片、force 删除清理原始文件。
 */
@org.springframework.test.context.TestPropertySource(properties = {
        "app.revisions.enabled=true", "app.revisions.vector-version=mock-v1", "app.zhipu.embedding-model=mock-embedding"
})
class DocumentApiIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/v1/documents";
    private static final long AWAIT_TIMEOUT_MS = 60000;

    private static final AtomicInteger IP_COUNTER = new AtomicInteger(100);

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private IngestionWorker worker;

    @Autowired
    private FileStorage fileStorage;

    private RequestPostProcessor nextIp() {
        String ip = "10.9." + IP_COUNTER.getAndIncrement() + ".5";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private JsonNode perform(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
            int expectedStatus) throws Exception {
        var result = mockMvc.perform(builder.with(nextIp()))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode perform(org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder builder,
            int expectedStatus) throws Exception {
        var result = mockMvc.perform(builder.with(nextIp()))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String createCategory(String name) throws Exception {
        String body = "{\"name\":\"" + name + "\", \"description\":\"文档测试描述\"}";
        JsonNode response = perform(post("/api/v1/categories")
                .contentType("application/json").content(body), 201);
        return response.path("data").path("id").asString();
    }

    private String upload(String categoryId, String fileName, byte[] content) throws Exception {
        var filePart = new MockMultipartFile("file", fileName, "application/octet-stream", content);
        JsonNode response = perform(multipart(BASE).file(filePart).param("categoryId", categoryId), 202);
        JsonNode first = response.path("data").path("results").get(0);
        org.assertj.core.api.Assertions.assertThat(first.path("accepted").asBoolean()).isTrue();
        return first.path("documentId").asString();
    }

    private String awaitStatus(String documentId, String... statuses) throws Exception {
        long deadline = System.currentTimeMillis() + AWAIT_TIMEOUT_MS;
        String last = "";
        while (System.currentTimeMillis() < deadline) {
            JsonNode doc = perform(get(BASE + "/" + documentId), 200);
            last = doc.path("data").path("status").asString();
            for (String status : statuses) {
                if (status.equals(last)) {
                    return last;
                }
            }
            Thread.sleep(150);
        }
        throw new AssertionError("等待状态超时，最后状态: " + last);
    }
    @Test
    void upload_allSixFormatsReachReadyWithinTwoMinutes() throws Exception {
        String categoryId = createCategory("入库全链路-" + UUID.randomUUID().toString().substring(0, 8));
        record Sample(String name, byte[] bytes) {
        }
        var samples = java.util.List.of(
                new Sample("指南.txt", SampleFiles.txt()),
                new Sample("GBK编码.txt", SampleFiles.txtGbk()),
                new Sample("手册.md", SampleFiles.md()),
                new Sample("白皮书.pdf", SampleFiles.pdf(3)),
                new Sample("报表.docx", SampleFiles.docx()),
                new Sample("数据.xlsx", SampleFiles.xlsx()),
                new Sample("旧表.xls", SampleFiles.xls()),
                new Sample("清单.csv", SampleFiles.csv()));
        for (Sample sample : samples) {
            String documentId = upload(categoryId, sample.name(), sample.bytes());
            String status = awaitStatus(documentId, "READY", "FAILED");
            assertThat(status).as(sample.name()).isEqualTo("READY");
        }
    }

    @Test
    void upload_readyDocumentsHaveChunksVectorAndText() throws Exception {
        String categoryId = createCategory("向量检查-" + UUID.randomUUID().toString().substring(0, 8));
        String documentId = upload(categoryId, "向量样例.txt", SampleFiles.txt());
        assertThat(awaitStatus(documentId, "READY")).isEqualTo("READY");

        JsonNode doc = perform(get(BASE + "/" + documentId), 200).path("data");
        assertThat(doc.path("chunkCount").asLong()).isGreaterThan(0);
        assertThat(doc.path("categoryName").asString()).isNotEmpty();
        assertThat(doc.path("charCount").asLong()).isGreaterThan(0);
        assertThat(doc.path("embeddingModel").asString()).isEqualTo("mock-embedding");
        assertThat(doc.path("embeddingDimensions").asInt()).isEqualTo(1024);

        JsonNode chunks = perform(get(BASE + "/" + documentId + "/chunks"), 200).path("data");
        assertThat(chunks.path("total").asLong()).isGreaterThan(0);
        JsonNode firstChunk = chunks.path("items").get(0);
        assertThat(firstChunk.path("chunkIndex").asInt()).isEqualTo(0);
        assertThat(firstChunk.path("content").asString()).isNotEmpty();

        JsonNode vector = perform(get("/api/v1/chunks/" + firstChunk.path("id").asString() + "/vector"), 200)
                .path("data");
        assertThat(vector.path("dimensions").asInt()).isEqualTo(1024);
        assertThat(vector.path("values").size()).isEqualTo(1024);
        assertThat(vector.path("norm").asDouble()).isGreaterThan(0);

        JsonNode text = perform(get(BASE + "/" + documentId + "/text"), 200).path("data");
        assertThat(text.path("content").asString()).contains("个人知识库使用指南");
    }

    @Test
    void upload_rejectsInvalidFilesAtSubmitTime() throws Exception {
        String categoryId = createCategory("拒收-" + UUID.randomUUID().toString().substring(0, 8));

        // 改了扩展名：txt 内容伪装成 pdf
        var disguised = new MockMultipartFile("file", "伪装.pdf", "application/pdf", SampleFiles.txt());
        JsonNode response = perform(multipart(BASE).file(disguised).param("categoryId", categoryId), 202);
        JsonNode result = response.path("data").path("results").get(0);
        assertThat(result.path("accepted").asBoolean()).isFalse();
        assertThat(result.path("code").asString()).isEqualTo("UNSUPPORTED_FILE_TYPE");

        // 0 字节
        var empty = new MockMultipartFile("file", "空.txt", "text/plain", new byte[0]);
        JsonNode emptyResponse = perform(multipart(BASE).file(empty).param("categoryId", categoryId), 202);
        assertThat(emptyResponse.path("data").path("results").get(0).path("code").asString())
                .isEqualTo("VALIDATION_FAILED");

        // 清单之外的格式
        var exe = new MockMultipartFile("file", "程序.exe", "application/octet-stream", new byte[]{1, 2, 3});
        JsonNode exeResponse = perform(multipart(BASE).file(exe).param("categoryId", categoryId), 202);
        JsonNode exeResult = exeResponse.path("data").path("results").get(0);
        assertThat(exeResult.path("code").asString()).isEqualTo("UNSUPPORTED_FILE_TYPE");
        assertThat(exeResult.path("message").asString()).contains("txt、md、pdf、docx、xlsx、xls、csv");

        // 知识库不存在 → 404
        perform(multipart(BASE)
                .file(new MockMultipartFile("file", "a.txt", "text/plain", SampleFiles.txt()))
                .param("categoryId", UUID.randomUUID().toString()), 404);

        // 缺少 categoryId → 400
        mockMvc.perform(multipart(BASE)
                        .file(new MockMultipartFile("file", "a.txt", "text/plain", SampleFiles.txt()))
                        .with(nextIp()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void revisionFailurePublicationHistoryAndRecovery() throws Exception {
        String category = createCategory("修订-" + UUID.randomUUID());
        byte[] original = "OLD-2048".getBytes(StandardCharsets.UTF_8);
        String id = upload(category, "manual.txt", original);
        assertThat(awaitStatus(id, "READY")).isEqualTo("READY");
        String path = BASE + "/" + id + "/revisions";
        var v1 = perform(get(path).param("categoryId", category), 200).path("data").get(0);
        String generation = v1.path("generation").asString();
        perform(get(path).param("categoryId", UUID.randomUUID().toString()), 404);
        String oldToken = impactToken(BASE + "/" + id);
        var bad = revisionRequest(path, category, generation, "broken.pdf", SampleFiles.encryptedPdf());
        perform(bad, 409);
        assertThat(perform(get(path).param("categoryId", category), 200).path("data").size()).isOne();
        assertThat(mockMvc.perform(get(BASE + "/" + id + "/file").with(nextIp())).andReturn()
                .getResponse().getContentAsByteArray()).isEqualTo(original);
        var same = revisionRequest(path, category, generation, "renamed.txt", original);
        assertThat(perform(same, 200).path("data").path("state").asString()).isEqualTo("UNCHANGED");
        var update = revisionRequest(path, category, generation, "manual.txt", "NEW-8192".getBytes(StandardCharsets.UTF_8));
        assertThat(perform(update, 200).path("data").path("revision").asInt()).isEqualTo(2);
        assertThat(perform(update, 200).path("data").path("revision").asInt()).isEqualTo(2);
        perform(delete(BASE + "/" + id).param("confirmation", oldToken), 409);
        var history = perform(get(path).param("categoryId", category), 200).path("data");
        assertThat(history.size()).isEqualTo(2);
        assertThat(mockMvc.perform(get(path + "/1/file").param("categoryId", category).with(nextIp()))
                .andReturn().getResponse().getContentAsByteArray()).isEqualTo(original);
        assertThat(jdbcClient.sql("SELECT content FROM kb_chunk WHERE document_id = ?").param(UUID.fromString(id))
                .query(String.class).single()).contains("NEW-8192").doesNotContain("OLD-2048");
        assertThat(jdbcClient.sql("SELECT content FROM kb_file_chunk_archive WHERE document_id = ?")
                .param(UUID.fromString(id)).query(String.class).single()).contains("OLD-2048");
        var restore = post(path + "/1/restore").param("categoryId", category).param("baseline", "2")
                .param("generation", history.get(0).path("generation").asString())
                .param("operation", UUID.randomUUID().toString());
        assertThat(perform(restore, 200).path("data").path("revision").asInt()).isEqualTo(3);
        assertThat(mockMvc.perform(get(BASE + "/" + id + "/file").with(nextIp())).andReturn()
                .getResponse().getContentAsByteArray()).isEqualTo(original);
        perform(delete(BASE + "/" + id).param("confirmation", impactToken(BASE + "/" + id)), 200);
        perform(get(path).param("categoryId", category), 404);
    }

    private org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder revisionRequest(
            String path, String category, String generation, String name, byte[] bytes) {
        var request = multipart(path).file(new MockMultipartFile("file", name, "application/octet-stream", bytes));
        request.param("categoryId", category).param("baseline", "1").param("generation", generation)
                .param("operation", UUID.randomUUID().toString());
        return request;
    }

    @Test
    void citationsBindArchivedChunkAndDisappearOnRevocation() throws Exception {
        String category = createCategory("引用-" + UUID.randomUUID());
        String id = upload(category, "manual.txt", "OLD-2048".getBytes(StandardCharsets.UTF_8));
        assertThat(awaitStatus(id, "READY")).isEqualTo("READY");
        UUID session = UUID.randomUUID();
        UUID message = UUID.randomUUID();
        UUID owner = UUID.fromString(category);
        UUID chunk = jdbcClient.sql("SELECT id FROM kb_chunk WHERE document_id = ?").param(UUID.fromString(id))
                .query(UUID.class).single();
        jdbcClient.sql("INSERT INTO chat_session(id,title) VALUES (?, 'test')").param(session).update();
        jdbcClient.sql("INSERT INTO chat_session_category(session_id,category_id) VALUES (?,?)").params(session, owner).update();
        jdbcClient.sql("INSERT INTO chat_message(id,session_id,role,content,status) VALUES (?,?,'ASSISTANT','OLD-2048','COMPLETE')")
                .params(message, session).update();
        jdbcClient.sql("""
                INSERT INTO chat_citation(message_id,rank,chunk_id,document_id,document_title,chunk_index,content,similarity,source_type)
                VALUES (?,1,?,?,'manual',0,'OLD-2048',1,'UPLOAD')
                """).params(message, chunk, UUID.fromString(id)).update();
        assertThat(citations.canReadFiles(session, java.util.Set.of(chunk))).isTrue();
        assertThat(chat.getMessage(message).citations().getFirst().fileState()).isEqualTo("CURRENT");
        String path = BASE + "/" + id + "/revisions";
        var v1 = perform(get(path).param("categoryId", category), 200).path("data").get(0);
        perform(revisionRequest(path, category, v1.path("generation").asString(), "manual.txt",
                "NEW-8192".getBytes(StandardCharsets.UTF_8)), 200);
        assertThat(citations.canReadFiles(session, java.util.Set.of(chunk))).isTrue();
        var old = chat.getMessage(message).citations().getFirst();
        var changes = revisions.compare(UUID.fromString(id), owner, 1, 2);
        assertThat(changes).singleElement().satisfies(diff -> {
            assertThat(diff.before()).contains("OLD-2048");
            assertThat(diff.after()).contains("NEW-8192");
        });
        assertThat(old.fileState()).isEqualTo("HISTORICAL");
        assertThat(old.fileRevision()).isOne();
        assertThat(old.content()).isEqualTo("OLD-2048");
        jdbcClient.sql("DELETE FROM chat_session_category WHERE session_id = ?").param(session).update();
        assertThat(citations.canReadFiles(session, java.util.Set.of(chunk))).isFalse();
        assertThat(chat.getMessage(message).citations().getFirst().content()).isEmpty();
        assertThat(chat.getMessage(message).content()).doesNotContain("OLD-2048");
    }

    @Autowired private com.zhaokx.personalkb.chat.application.ChatMessageQueryService chat;
    @Autowired private com.zhaokx.personalkb.chat.domain.ChatCitationRepository citations;

    @Test
    void workerSqlAndBackendTopOneAgreeAfterSwitch() throws Exception {
        String category = createCategory("召回-" + UUID.randomUUID());
        String id = upload(category, "facts.txt", "OLD-2048".getBytes(StandardCharsets.UTF_8));
        assertThat(awaitStatus(id, "READY")).isEqualTo("READY");
        UUID doc = UUID.fromString(id);
        UUID old = jdbcClient.sql("SELECT id FROM kb_chunk WHERE document_id = ?").param(doc).query(UUID.class).single();
        String path = BASE + "/" + id + "/revisions";
        var initial = perform(get(path).param("categoryId", category), 200).path("data").get(0);
        perform(revisionRequest(path, category, initial.path("generation").asString(), "facts.txt",
                "NEW-8192".getBytes(StandardCharsets.UTF_8)), 200);
        UUID current = jdbcClient.sql("SELECT id FROM kb_chunk WHERE document_id = ?").param(doc).query(UUID.class).single();
        assertThat(current).isNotEqualTo(old);
        assertThat(chunks.findById(old)).isEmpty();
        assertThat(chunks.loadVector(old)).isEmpty();
        var now = java.time.Instant.now();
        var query = new com.zhaokx.personalkb.document.domain.ChunkRepository.RetrievalQuery(
                List.of(UUID.fromString(category)), chunks.loadVector(current).orElseThrow(), 1, -1, -1, null, now, now, null, null, 1);
        assertThat(chunks.searchRelevant(query)).singleElement().satisfies(hit -> {
            assertThat(hit.chunk().id()).isEqualTo(current);
            assertThat(hit.chunk().content()).contains("NEW-8192");
        });
        String worker = java.nio.file.Files.readString(java.nio.file.Path.of("../mcp/src/retrieval.ts"));
        String marker = "const CHUNK_SEARCH_SQL = `";
        int start = worker.indexOf(marker) + marker.length();
        String sql = worker.substring(start, worker.indexOf("`;", start)).replaceAll("[$]([0-9]+)", ":p$1");
        String vector = jdbcClient.sql("SELECT embedding::text FROM kb_chunk WHERE id = ?").param(current)
                .query(String.class).single();
        var result = jdbcClient.sql(sql).param("p1", vector).param("p2", "{" + category + "}").param("p3", 1)
                .param("p4", -1).param("p5", -1).param("p6", now.toString()).param("p7", null).param("p8", null)
                .param("p9", now.toString()).param("p10", null).param("p11", null).param("p12", null)
                .param("p13", false).param("p14", null).param("p15", null).query().singleRow();
        assertThat(result.get("id")).isEqualTo(current);
        assertThat(result.get("content")).isEqualTo("NEW-8192");
    }

    @Autowired private com.zhaokx.personalkb.document.domain.ChunkRepository chunks;

    @Test
    void abandonedCandidateExpiresAndCleanupPreservesPublishedObject() throws Exception {
        String category = createCategory("恢复-" + UUID.randomUUID());
        String id = upload(category, "manual.txt", SampleFiles.txt());
        assertThat(awaitStatus(id, "READY")).isEqualTo("READY");
        UUID doc = UUID.fromString(id);
        String current = jdbcClient.sql("SELECT storage_key FROM kb_document WHERE id = ?").param(doc).query(String.class).single();
        String orphan = UUID.randomUUID() + ".txt";
        fileStorage.store(orphan, SampleFiles.txt());
        jdbcClient.sql("""
                INSERT INTO kb_file_attempt(document_id,request_id,category_id,baseline,generation,file_name,
                  content_sha256,storage_key,state,expires_at)
                VALUES (?,gen_random_uuid(),?,1,0,'manual.txt',repeat('a',64),?,'BUILDING',now()-interval '1 minute')
                """).params(doc, UUID.fromString(category), orphan).update();
        perform(get(BASE + "/" + id + "/delete-impact"), 409);
        revisions.recover();
        assertThat(jdbcClient.sql("SELECT state FROM kb_file_attempt WHERE document_id = ?").param(doc)
                .query(String.class).single()).isEqualTo("FAILED");
        assertThat(fileStorage.exists(orphan)).isTrue();
        jdbcClient.sql("INSERT INTO kb_file_cleanup(storage_key, not_before) VALUES (?,now())").param(current).update();
        jdbcClient.sql("UPDATE kb_file_cleanup SET not_before = now() WHERE storage_key = ?").param(orphan).update();
        revisions.recover();
        assertThat(fileStorage.exists(orphan)).isFalse();
        assertThat(fileStorage.exists(current)).isTrue();
        perform(get(BASE + "/" + id + "/delete-impact"), 200);
    }

    @Autowired private com.zhaokx.personalkb.document.application.FileRevisionService revisions;

    @Test
    void explicitConsolidationHidesOnlySelectedCopyAndCanBeUndone() throws Exception {
        String category = createCategory("副本-" + UUID.randomUUID());
        String primary = upload(category, "main.txt", SampleFiles.txt());
        var match = submitFile(category, "copy.txt", SampleFiles.txt(), null, null);
        var copy = submitFile(category, "copy.txt", SampleFiles.txt(), UUID.randomUUID().toString(),
                match.path("copyBaseline").asString());
        String secondary = copy.path("documentId").asString();
        assertThat(awaitStatus(primary, "READY")).isEqualTo("READY");
        assertThat(awaitStatus(secondary, "READY")).isEqualTo("READY");
        String choices = BASE + "/" + primary + "/revisions/copies";
        var candidate = perform(get(choices).param("categoryId", category), 200).path("data").get(0);
        assertThat(candidate.path("id").asString()).isEqualTo(secondary);
        String operation = choices + "/" + secondary;
        var merge = post(operation).param("categoryId", category).param("merge", "true")
                .param("confirmation", candidate.path("confirmation").asString());
        perform(merge, 200);
        perform(merge, 409);
        perform(get(BASE + "/" + secondary), 404);
        perform(get(BASE + "/" + primary), 200);
        assertThat(chunks.countByDocument(UUID.fromString(secondary), null)).isZero();
        assertThat(perform(get(BASE).param("categoryId", category), 200).path("data").path("total").asInt()).isOne();
        var linked = perform(get(choices).param("categoryId", category), 200).path("data").get(0);
        assertThat(linked.path("linked").asBoolean()).isTrue();
        perform(post(operation).param("categoryId", category).param("merge", "false")
                .param("confirmation", linked.path("confirmation").asString()), 200);
        perform(get(BASE + "/" + secondary), 200);
        assertThat(chunks.countByDocument(UUID.fromString(secondary), null)).isPositive();
        assertThat(jdbcClient.sql("SELECT count(*) FROM kb_file_alias_event WHERE category_id = ?")
                .param(UUID.fromString(category)).query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void reuseRequiresSamePipelineAndPreservesCurrentText() throws Exception {
        String category = createCategory("向量复用-" + UUID.randomUUID());
        String id = upload(category, "manual.txt", SampleFiles.txt());
        assertThat(awaitStatus(id, "READY")).isEqualTo("READY");
        UUID doc = UUID.fromString(id);
        String prefix = "unchanged ".repeat(240);
        double[] expected = null;
        for (int revision = 1; revision <= 3; revision++) {
            var current = revisions.history(doc, UUID.fromString(category)).getFirst();
            var base = new com.zhaokx.personalkb.document.application.FileRevisionService.Base(
                    doc, UUID.fromString(category), revision, current.generation(), UUID.randomUUID());
            if (revision == 3) {
                jdbcClient.sql("UPDATE kb_file_revision SET vector_pipeline = 'other' WHERE document_id = ? AND revision = 3")
                        .param(doc).update();
            }
            var result = revisions.replace(base, "manual.txt", (prefix + "END-" + revision).getBytes(StandardCharsets.UTF_8));
            assertThat(result.revision()).isEqualTo(revision + 1);
            int reused = jdbcClient.sql("SELECT reused_chunks FROM kb_file_revision WHERE document_id = ? AND revision = ?")
                    .params(doc, revision + 1).query(Integer.class).single();
            if (revision == 2) {
                assertThat(reused).isPositive();
            } else {
                assertThat(reused).isZero();
            }
            var currentChunks = chunks.findByDocument(doc, null, 0, 100);
            assertThat(currentChunks.getLast().content()).endsWith("END-" + revision);
            double[] first = chunks.loadVector(currentChunks.getFirst().id()).orElseThrow();
            if (expected == null) {
                expected = first;
            }
            assertThat(first).containsExactly(expected);
            var now = java.time.Instant.now();
            var query = new com.zhaokx.personalkb.document.domain.ChunkRepository.RetrievalQuery(
                    List.of(UUID.fromString(category)), expected, 1, -1, -1, null, now, now, null, null, 1);
            assertThat(chunks.searchRelevant(query)).singleElement().satisfies(hit ->
                    assertThat(hit.chunk().content()).isEqualTo(currentChunks.getFirst().content()));
        }
    }

    @Test
    void disabledAndOutOfScopeRolloutsKeepReadAccessButRejectWrites() throws Exception {
        String category = createCategory("停写-" + UUID.randomUUID());
        String id = upload(category, "manual.txt", SampleFiles.txt());
        assertThat(awaitStatus(id, "READY")).isEqualTo("READY");
        UUID owner = UUID.fromString(category);
        UUID doc = UUID.fromString(id);
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        var file = new MockMultipartFile("file", "manual.txt", "text/plain", SampleFiles.txt());
        for (boolean enabled : List.of(true, false)) {
            var controller = new com.zhaokx.personalkb.document.api.FileRevisionController(
                    revisions, aliases, enabled, enabled ? List.of(UUID.randomUUID()) : List.of());
            assertThat(controller.file(doc, 1, owner).getBody()).isEqualTo(SampleFiles.txt());
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                    controller.update(doc, owner, 1, 0, UUID.randomUUID(), file, request))
                    .isInstanceOf(com.zhaokx.personalkb.common.api.ApiException.class)
                    .hasMessageContaining("暂未开启");
        }
    }

    @Autowired private com.zhaokx.personalkb.document.application.FileAliasService aliases;

    @Test
    void competingUpdatesPublishOneGeneration() throws Exception {
        String category = createCategory("并发修订-" + UUID.randomUUID());
        String id = upload(category, "manual.txt", SampleFiles.txt());
        assertThat(awaitStatus(id, "READY")).isEqualTo("READY");
        String path = BASE + "/" + id + "/revisions";
        var v1 = perform(get(path).param("categoryId", category), 200).path("data").get(0);
        String generation = v1.path("generation").asString();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<Integer> replace = () -> {
                var request = revisionRequest(path, category, generation, "manual.txt",
                        UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
                gate.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return mockMvc.perform(request.with(nextIp())).andReturn().getResponse().getStatus();
            };
            var first = pool.submit(replace);
            var second = pool.submit(replace);
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(perform(get(path).param("categoryId", category), 200).path("data").size()).isEqualTo(2);
    }

    @Test
    void moveRequiresDestinationBoundPreviewAndRejectsConflicts() throws Exception {
        String from = createCategory("来源-" + UUID.randomUUID());
        String destination = createCategory("目标-" + UUID.randomUUID());
        String id = upload(from, "a.txt", SampleFiles.txt());
        assertThat(awaitStatus(id, "READY")).isEqualTo("READY");
        String path = BASE + "/" + id;
        JsonNode preview = perform(get(path + "/delete-impact").param("destination", destination), 200).path("data");
        assertThat(preview.path("allowed").asBoolean()).isTrue();
        perform(post(path + "/move").param("destination", destination), 409);
        perform(post(path + "/move").param("destination", destination).param("confirmation", impactToken(path)), 409);
        perform(post(path + "/move").param("destination", destination)
                .param("confirmation", preview.path("confirmation").asString()), 200);
        assertThat(perform(get(path), 200).path("data").path("categoryId").asString()).isEqualTo(destination);
        assertThat(jdbcClient.sql("SELECT DISTINCT category_id FROM kb_chunk WHERE document_id = ?")
                .param(UUID.fromString(id)).query(UUID.class).single()).isEqualTo(UUID.fromString(destination));
        upload(from, "a.txt", SampleFiles.txt());
        JsonNode blocked = perform(get(path + "/delete-impact").param("destination", from), 200).path("data");
        assertThat(blocked.path("allowed").asBoolean()).isFalse();
        perform(post(path + "/move").param("destination", from)
                .param("confirmation", blocked.path("confirmation").asString()), 409);
    }

    @Test
    void requestKeyAndDestructiveConfirmationAreScoped() throws Exception {
        String category = createCategory("保护-" + UUID.randomUUID());
        String key = UUID.randomUUID().toString();
        var request = multipart(BASE).file(new MockMultipartFile("file", "a.txt", "text/plain", SampleFiles.txt()));
        request.param("categoryId", category).param("requestIds", key);
        String id = perform(request, 202).path("data").path("results").get(0).path("documentId").asString();
        assertThat(awaitStatus(id, "READY")).isEqualTo("READY");
        assertThat(perform(request, 202).path("data").path("results").get(0).path("documentId").asString()).isEqualTo(id);
        var changed = multipart(BASE).file(new MockMultipartFile("file", "b.txt", "text/plain", SampleFiles.md()));
        changed.param("categoryId", category).param("requestIds", key);
        assertThat(perform(changed, 202).path("data").path("results").get(0).path("accepted").asBoolean()).isFalse();
        String path = "/api/v1/categories/" + category;
        String old = impactToken(path);
        perform(delete(path + "?force=true"), 409);
        upload(category, "new.md", SampleFiles.md());
        perform(delete(path + "?force=true").param("confirmation", old), 409);
        perform(delete(BASE + "/" + id).param("confirmation", old), 409);
        perform(delete(BASE + "/" + id).param("confirmation", impactToken(BASE + "/" + id)), 200);
        assertThat(perform(request, 202).path("data").path("results").get(0).path("accepted").asBoolean()).isFalse();
    }

    @Test
    void mixedBatchPreservesOrderAndDoesNotDuplicateWork() throws Exception {
        String category = createCategory("混合-" + UUID.randomUUID());
        String id = upload(category, "a.txt", SampleFiles.txt());
        var request = multipart(BASE)
                .file(new MockMultipartFile("file", "new.txt", "text/plain", "NEW-8192".getBytes(StandardCharsets.UTF_8)))
                .file(new MockMultipartFile("file", "bad.txt", "text/plain", SampleFiles.txt()) {
                    @Override
                    public byte[] getBytes() throws java.io.IOException {
                        throw new java.io.IOException("synthetic read failure");
                    }
                })
                .file(new MockMultipartFile("file", "a.txt", "text/plain", "changed".getBytes(StandardCharsets.UTF_8)))
                .file(new MockMultipartFile("file", "a.txt", "text/plain", SampleFiles.txt()))
                .file(new MockMultipartFile("file", "bad.exe", "text/plain", SampleFiles.txt()));
        request.param("categoryId", category);
        JsonNode rows = perform(request, 202).path("data").path("results");
        assertThat(rows.size()).isEqualTo(5);
        assertThat(rows.get(0).path("accepted").asBoolean()).isTrue();
        assertThat(rows.get(1).path("code").asString()).isEqualTo("STORAGE_ERROR");
        assertThat(rows.get(2).path("code").asString()).isEqualTo("DOCUMENT_STATE_CONFLICT");
        assertThat(rows.get(3).path("documentId").asString()).isEqualTo(id);
        assertThat(rows.get(3).path("unchanged").asBoolean()).isTrue();
        assertThat(rows.get(4).path("accepted").asBoolean()).isFalse();
        assertThat(jdbcClient.sql("SELECT count(*) FROM kb_document WHERE category_id = ?")
                .param(UUID.fromString(category)).query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void concurrentFirstUploadAndCategoryIsolation() throws Exception {
        String category = createCategory("并发-" + UUID.randomUUID());
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<String> request = () -> {
                gate.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return upload(category, "a.txt", SampleFiles.txt());
            };
            var a = pool.submit(request);
            var b = pool.submit(request);
            String id = a.get();
            assertThat(b.get()).isEqualTo(id);
            assertThat(upload(createCategory("隔离-" + UUID.randomUUID()), "a.txt", SampleFiles.txt()))
                    .isNotEqualTo(id);
            JsonNode changed = submitFile(category, "a.txt", "NEW-8192".getBytes(StandardCharsets.UTF_8), null, null);
            assertThat(changed.path("accepted").asBoolean()).isFalse();
            assertThat(changed.path("matches").size()).isOne();
            assertThat(changed.path("matches").get(0).path("id").asString()).isEqualTo(id);
        }
    }

    private JsonNode submitFile(String category, String name, byte[] bytes, String key, String baseline) throws Exception {
        var request = multipart(BASE).file(new MockMultipartFile("file", name, "text/plain", bytes));
        request.param("categoryId", category);
        if (key != null) {
            request.param("copyRequestId", key).param("copyBaseline", baseline);
        }
        return perform(request, 202).path("data").path("results").get(0);
    }

    @Test
    void upload_duplicateSkippedAndExplicitCopyBothReady() throws Exception {
        String categoryId = createCategory("同名-" + UUID.randomUUID().toString().substring(0, 8));
        String first = upload(categoryId, "同名文件.txt", SampleFiles.txt());
        JsonNode duplicate = submitFile(categoryId, "同名文件.txt", SampleFiles.txt(), null, null);
        assertThat(duplicate.path("unchanged").asBoolean()).isTrue();
        assertThat(duplicate.path("documentId").asString()).isEqualTo(first);
        JsonNode conflict = submitFile(categoryId, "副本.txt", SampleFiles.txt(), null, null);
        assertThat(conflict.path("accepted").asBoolean()).isFalse();
        assertThat(conflict.path("matches").size()).isOne();
        String baseline = duplicate.path("copyBaseline").asString();
        String key = UUID.randomUUID().toString();
        JsonNode copy = submitFile(categoryId, "同名文件.txt", SampleFiles.txt(), key, baseline);
        assertThat(copy.path("accepted").asBoolean()).isTrue();
        String second = copy.path("documentId").asString();
        assertThat(submitFile(categoryId, "同名文件.txt", SampleFiles.txt(), key, baseline)
                .path("documentId").asString()).isEqualTo(second);
        assertThat(submitFile(categoryId, "变更.txt", SampleFiles.txt(), key, baseline)
                .path("accepted").asBoolean()).isFalse();
        assertThat(submitFile(categoryId, "同名文件.txt", SampleFiles.txt(), UUID.randomUUID().toString(), baseline)
                .path("accepted").asBoolean()).isFalse();
        assertThat(submitFile(categoryId, "同名文件.txt", SampleFiles.txt(), null, null)
                .path("matches").size()).isEqualTo(2);
        assertThat(first).isNotEqualTo(second);
        assertThat(awaitStatus(first, "READY")).isEqualTo("READY");
        assertThat(awaitStatus(second, "READY")).isEqualTo("READY");
    }

    @Test
    void deleteAndRetry_followStateMachineRules() throws Exception {
        String categoryId = createCategory("状态机-" + UUID.randomUUID().toString().substring(0, 8));
        String documentId = upload(categoryId, "状态机.txt", SampleFiles.txt());
        assertThat(awaitStatus(documentId, "READY")).isEqualTo("READY");
        jdbcClient.sql("UPDATE kb_document SET status = 'PROCESSING', updated_at = now() WHERE id = :id")
                .param("id", UUID.fromString(documentId)).update();
        perform(delete(BASE + "/" + documentId), 409);
        perform(post(BASE + "/" + documentId + "/retry"), 409);
        jdbcClient.sql("""
                UPDATE kb_document SET status = 'FAILED', error_code = 'PARSE_NO_TEXT',
                    error_message = 'no text', updated_at = now()
                WHERE id = :id
                """)
                .param("id", UUID.fromString(documentId)).update();
        perform(post(BASE + "/" + documentId + "/retry"), 202);
        assertThat(awaitStatus(documentId, "READY")).isEqualTo("READY");
        String storageKey = jdbcClient.sql("SELECT storage_key FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(documentId)).query(String.class).single();
        perform(delete(BASE + "/" + documentId), 409);
        perform(delete(BASE + "/" + documentId).param("confirmation", impactToken(BASE + "/" + documentId)), 200);
        perform(get(BASE + "/" + documentId), 404);
        assertThat(fileStorage.exists(storageKey)).isFalse();
        perform(delete(BASE + "/" + UUID.randomUUID()), 404);
        perform(post(BASE + "/" + UUID.randomUUID() + "/retry"), 404);
    }

    @Test
    void list_supportsFiltersIdsAndSort() throws Exception {
        String categoryA = createCategory("筛选A-" + UUID.randomUUID().toString().substring(0, 8));
        String categoryB = createCategory("筛选B-" + UUID.randomUUID().toString().substring(0, 8));
        String docA = upload(categoryA, "筛选样例甲.txt", SampleFiles.txt());
        String docB = upload(categoryB, "筛选样例乙.txt", SampleFiles.txt());
        awaitStatus(docA, "READY");
        awaitStatus(docB, "READY");
        JsonNode byCategory = perform(get(BASE).param("categoryId", categoryA), 200).path("data");
        assertThat(byCategory.path("total").asLong()).isEqualTo(1);
        assertThat(byCategory.path("items").get(0).path("id").asString()).isEqualTo(docA);
        JsonNode byKeyword = perform(get(BASE).param("keyword", "样例甲"), 200).path("data");
        assertThat(byKeyword.path("total").asLong()).isEqualTo(1);
        JsonNode byIds = perform(get(BASE).param("ids", docA + "," + docB).param("sort", "createdAt,asc"), 200).path("data");
        assertThat(byIds.path("items").size()).isEqualTo(2);
        assertThat(byIds.path("items").get(0).path("id").asString()).isEqualTo(docA);
        perform(get(BASE).param("status", "NOPE"), 400);
        perform(get(BASE).param("sort", "title,asc"), 400);
        String manyIds = "11111111-1111-1111-1111-111111111111";
        for (int i = 0; i < 50; i++) {
            manyIds = manyIds + "," + "11111111-1111-1111-1111-111111111111";
        }
        perform(get(BASE).param("ids", manyIds), 400);
    }
    @Test
    void download_returnsOriginalBytesWithAttachmentHeader() throws Exception {
        String categoryId = createCategory("下载-" + UUID.randomUUID().toString().substring(0, 8));
        String documentId = upload(categoryId, "下载样例.txt", SampleFiles.txt());
        awaitStatus(documentId, "READY");
        var result = mockMvc.perform(get(BASE + "/" + documentId + "/file").with(nextIp()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(result.getResponse().getContentAsByteArray()).isEqualTo(SampleFiles.txt());
        assertThat(result.getResponse().getHeader("Content-Disposition")).contains("attachment");
    }

    @Test
    void chunks_supportKeywordPaginationAndSimilar() throws Exception {
        String categoryId = createCategory("切片-" + UUID.randomUUID().toString().substring(0, 8));
        String documentId = upload(categoryId, "切片样例.txt", SampleFiles.md());
        String documentB = upload(categoryId, "第二篇.txt", SampleFiles.txt());
        awaitStatus(documentId, "READY");
        awaitStatus(documentB, "READY");
        JsonNode chunks = perform(get(BASE + "/" + documentId + "/chunks").param("keyword", "福利").param("limit", "1"), 200).path("data");
        assertThat(chunks.path("items").size()).isEqualTo(1);
        JsonNode firstChunk = perform(get(BASE + "/" + documentId + "/chunks"), 200).path("data").path("items").get(0);
        JsonNode similar = perform(get("/api/v1/chunks/" + firstChunk.path("id").asString() + "/similar"), 200).path("data");
        // 同知识库里有另一篇文档的切片，结果必须非空（否则查询映射层根本没被执行）
        assertThat(similar.size()).isGreaterThanOrEqualTo(1);
        // mock 网关的向量是随机的，余弦相似度可能为负；断言它是有限值即可
        assertThat(Math.abs(similar.get(0).path("similarity").asDouble())).isLessThanOrEqualTo(1.0);
    }
    @Test
    void inspection_resetsStuckProcessingWithoutDuplicateChunks() throws Exception {
        String categoryId = createCategory("巡检-" + UUID.randomUUID().toString().substring(0, 8));
        String documentId = upload(categoryId, "巡检样例.txt", SampleFiles.txt());
        assertThat(awaitStatus(documentId, "READY")).isEqualTo("READY");
        long chunkCount = perform(get(BASE + "/" + documentId), 200).path("data").path("chunkCount").asLong();
        assertThat(chunkCount).isGreaterThan(0);
        jdbcClient.sql("UPDATE kb_document SET status = 'PROCESSING', updated_at = now() - interval '20 minutes' WHERE id = :id")
                .param("id", UUID.fromString(documentId)).update();
        worker.inspect();
        assertThat(awaitStatus(documentId, "READY")).isEqualTo("READY");
        long chunkRows = jdbcClient.sql("SELECT COUNT(*) FROM kb_chunk WHERE document_id = :id")
                .param("id", UUID.fromString(documentId)).query(Long.class).single();
        assertThat(chunkRows).isEqualTo(chunkCount);
        int distinctIndexes = jdbcClient.sql("SELECT COUNT(DISTINCT chunk_index) FROM kb_chunk WHERE document_id = :id")
                .param("id", UUID.fromString(documentId)).query(Integer.class).single();
        assertThat(distinctIndexes).isEqualTo((int) chunkRows);
    }
    @Test
    void inspection_autoRetriesTransientFailureUpToThreeAttempts() throws Exception {
        String categoryId = createCategory("自动重试-" + UUID.randomUUID().toString().substring(0, 6));
        String documentId = insertFailedDocument(categoryId, 1);
        worker.inspect();
        assertThat(awaitStatus(documentId, "READY", "FAILED")).isEqualTo("READY");
        String stuckId = insertFailedDocument(categoryId, 3);
        worker.inspect();
        JsonNode stuck = perform(get(BASE + "/" + stuckId), 200).path("data");
        assertThat(stuck.path("status").asString()).isEqualTo("FAILED");
        assertThat(stuck.path("processingAttempts").asInt()).isEqualTo(3);
    }

    private String insertFailedDocument(String categoryId, int attempts) {
        String id = UUID.randomUUID().toString();
        String storageKey = "seeded-" + id + ".txt";
        fileStorage.store(storageKey, SampleFiles.txt());
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status, error_code,
                    error_message, file_name, file_extension, mime_type, file_size, storage_key,
                    content_sha256, processing_attempts)
                VALUES (:id::uuid, :categoryId::uuid, 'UPLOAD', '自动重试样例', 'FAILED', 'EMBEDDING_FAILED',
                    'seeded', '自动重试样例.txt', 'txt', 'text/plain', 100, :storageKey, 'seeded-hash', :attempts)
                """)
                .param("id", id).param("categoryId", categoryId).param("storageKey", storageKey).param("attempts", attempts)
                .update();
        return id;
    }
    @Test
    void forceDeleteCategory_cleansOriginalFiles() throws Exception {
        String categoryId = createCategory("强制删除-" + UUID.randomUUID().toString().substring(0, 8));
        String documentId = upload(categoryId, "强制删除样例.txt", SampleFiles.txt());
        assertThat(awaitStatus(documentId, "READY")).isEqualTo("READY");
        String storageKey = jdbcClient.sql("SELECT storage_key FROM kb_document WHERE id = :id")
                .param("id", UUID.fromString(documentId)).query(String.class).single();
        assertThat(fileStorage.exists(storageKey)).isTrue();
        perform(delete("/api/v1/categories/" + categoryId + "?force=true")
                .param("confirmation", impactToken("/api/v1/categories/" + categoryId)), 200);
        assertThat(fileStorage.exists(storageKey)).isFalse();
    }

    @Test
    void scanPdf_failsWithReadableNoTextReason() throws Exception {
        String categoryId = createCategory("扫描件-" + UUID.randomUUID().toString().substring(0, 8));
        String documentId = upload(categoryId, "扫描件.pdf", SampleFiles.scannedPdf());
        assertThat(awaitStatus(documentId, "FAILED")).isEqualTo("FAILED");
        JsonNode doc = perform(get(BASE + "/" + documentId), 200).path("data");
        assertThat(doc.path("errorCode").asString()).isEqualTo("PARSE_NO_TEXT");
        assertThat(doc.path("errorMessage").asString()).contains("无可提取文本");
    }
    @Test
    void encryptedPdf_failsWithReadableReason() throws Exception {
        String categoryId = createCategory("加密-" + UUID.randomUUID().toString().substring(0, 8));
        String documentId = upload(categoryId, "加密.pdf", SampleFiles.encryptedPdf());
        assertThat(awaitStatus(documentId, "FAILED")).isEqualTo("FAILED");
        JsonNode doc = perform(get(BASE + "/" + documentId), 200).path("data");
        assertThat(doc.path("errorCode").asString()).isEqualTo("PARSE_ENCRYPTED_OR_CORRUPT");
        assertThat(doc.path("errorMessage").asString()).contains("加密");
    }

    /** B6：multipart 读取失败逐文件返回 STORAGE_ERROR，不再兜底成空文件误报空文件无法处理。 */
    @Test
    void upload_unreadableFile_rejectedWithStorageErrorNotValidation() throws Exception {
        String categoryId = createCategory("读取失败-" + UUID.randomUUID().toString().substring(0, 8));
        var unreadable = new MockMultipartFile("file", "坏文件.txt", "text/plain", SampleFiles.txt()) {
            @Override
            public byte[] getBytes() throws java.io.IOException {
                throw new java.io.IOException("模拟 multipart 读取失败");
            }
        };
        var good = new MockMultipartFile("file", "好文件.txt", "text/plain", SampleFiles.txt());
        JsonNode body = perform(multipart(BASE).file(unreadable).file(good).param("categoryId", categoryId), 202);
        JsonNode results = body.path("data").path("results");
        assertThat(results.size()).isEqualTo(2);
        JsonNode bad = results.get(0);
        assertThat(bad.path("fileName").asText()).isEqualTo("坏文件.txt");
        assertThat(bad.path("accepted").asBoolean()).isFalse();
        assertThat(bad.path("code").asText()).isEqualTo("STORAGE_ERROR");
        assertThat(bad.path("message").asText()).contains("读取失败");
        assertThat(results.get(1).path("accepted").asBoolean()).isTrue();

        // 单个不可读文件：同样逐文件拒收（202），不再整体报错
        JsonNode single = perform(multipart(BASE).file(unreadable).param("categoryId", categoryId), 202);
        assertThat(single.path("data").path("results").get(0).path("code").asText()).isEqualTo("STORAGE_ERROR");
    }
}
