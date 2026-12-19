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
        perform(delete("/api/v1/categories/" + categoryId + "?force=true").param("confirmation", impactToken("/api/v1/categories/" + categoryId)), 200);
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
