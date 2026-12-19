package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.document.domain.FileStorage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 20.5 备忘图片（里程碑四第一批）：表单保存（带图/不带图/只有图）、JSON 收法照旧、
 * 追加多张、删除一张、读取一张（字节与 Content-Type）、备忘对象 images 数组
 * （列表与详情也带）、删除备忘以后图片 404 且文件被删、强制删除知识库连图片文件一起清、
 * 路径里的图片编号不属于这条备忘返回 404、尽力删除失败不报错。
 */
class MemoImageApiIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/v1/memos";
    private static final AtomicInteger IP_COUNTER = new AtomicInteger(3000);

    /** 真实 1×1 PNG（67 字节）：魔数探测能识别为 image/png。 */
    private static final byte[] PNG_1X1 = {
        (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D,
        0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08,
        0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, (byte) 0xC4, (byte) 0x89, 0x00, 0x00, 0x00,
        0x0D, 0x49, 0x44, 0x41, 0x54, 0x78, (byte) 0x9C, 0x63, 0x00, 0x01, 0x00, 0x00,
        0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, (byte) 0xB4, 0x00, 0x00, 0x00, 0x00, 0x49,
        0x45, 0x4E, 0x44, (byte) 0xAE, 0x42, 0x60, (byte) 0x82
    };

    /** 最小 JPEG（FF D8 FF 开头，Tika 按 SOI 魔数识别为 image/jpeg）。 */
    private static final byte[] JPEG_MIN = {
        (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 0x4A, 0x46,
        0x49, 0x46, 0x00, 0x01
    };

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private FileStorage fileStorage;

    // ---------- helpers ----------

    private RequestPostProcessor nextIp() {
        String ip = "10.16." + IP_COUNTER.getAndIncrement() + ".5";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private JsonNode perform(MockHttpServletRequestBuilder builder, int expectedStatus) throws Exception {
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

    /** multipart 保存备忘（content 可为 null 表示不带 content 字段）。 */
    private JsonNode postMemoForm(String content, byte[]... images) throws Exception {
        var builder = multipart(BASE);
        if (content != null) {
            builder.param("content", content);
        }
        for (int i = 0; i < images.length; i++) {
            builder.file(new MockMultipartFile("images", "图" + i + ".png", "image/png", images[i]));
        }
        return perform(builder, 201);
    }

    private String createMemoByJson(String content) throws Exception {
        return perform(post(BASE).contentType("application/json")
                .content("{\"content\":\"" + content + "\"}"), 201)
                .path("data").path("id").asString();
    }

    private JsonNode getMemo(String id) throws Exception {
        return perform(get(BASE + "/" + id), 200);
    }

    private JsonNode appendImages(String memoId, byte[]... images) throws Exception {
        var builder = multipart(BASE + "/" + memoId + "/images");
        for (int i = 0; i < images.length; i++) {
            builder.file(new MockMultipartFile("images", "追加" + i + ".png", "image/png", images[i]));
        }
        return perform(builder, 201);
    }

    private JsonNode deleteImage(String memoId, String imageId, int expectedStatus) throws Exception {
        return perform(delete(BASE + "/" + memoId + "/images/" + imageId), expectedStatus);
    }

    private JsonNode readImage(String memoId, String imageId, int expectedStatus) throws Exception {
        return perform(get(BASE + "/" + memoId + "/images/" + imageId), expectedStatus);
    }

    private String storageKeyOf(String memoId, String imageId) {
        return jdbcClient.sql("SELECT storage_key FROM kb_memo_image WHERE id = :id AND document_id = :doc")
                .param("id", UUID.fromString(imageId))
                .param("doc", UUID.fromString(memoId))
                .query(String.class)
                .single();
    }

    private String categoryName(String name) throws Exception {
        return perform(post("/api/v1/categories").contentType("application/json")
                .content("{\"name\":\"" + name + "\",\"description\":\"备忘图片测试库\"}"), 201)
                .path("data").path("id").asString();
    }

    private void assertImageItem(JsonNode image, int seq, String mimeType, int byteSize) {
        assertThat(image.path("seq").asInt()).isEqualTo(seq);
        assertThat(image.path("mimeType").asString()).isEqualTo(mimeType);
        assertThat(image.path("byteSize").asLong()).isEqualTo(byteSize);
        assertThat(image.path("recState").asString()).isEqualTo("PENDING");
        assertThat(image.path("recText").isNull()).isTrue();
        assertThat(image.path("recEdited").isBoolean()).isTrue();
        assertThat(image.path("recEdited").asBoolean()).isFalse();
        assertThat(image.path("imageId").asString()).isNotEmpty();
    }

    // ---------- 保存：表单带图 / 不带图 / 只有图；JSON 照旧 ----------

    @Test
    void createForm_withImage_responseDetailAndListCarryImages() throws Exception {
        String categoryId = categoryName("图片保存-" + UUID.randomUUID().toString().substring(0, 8));
        var builder = multipart(BASE);
        builder.param("content", "带图的备忘");
        builder.param("categoryId", categoryId);
        builder.file(new MockMultipartFile("images", "a.png", "image/png", PNG_1X1));
        JsonNode data = perform(builder, 201).path("data");
        assertThat(data.path("content").asString()).isEqualTo("带图的备忘");
        assertThat(data.path("images")).hasSize(1);
        assertImageItem(data.path("images").get(0), 1, "image/png", PNG_1X1.length);

        // 详情带同样的 images
        JsonNode detail = getMemo(data.path("id").asString()).path("data");
        assertThat(detail.path("images").get(0).path("imageId").asString())
                .isEqualTo(data.path("images").get(0).path("imageId").asString());

        // 列表每一项也带 images
        var listBuilder = get(BASE).param("categoryId", categoryId);
        JsonNode items = perform(listBuilder, 200).path("data").path("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).path("images")).hasSize(1);
        assertThat(items.get(0).path("images").get(0).path("imageId").asString())
                .isEqualTo(data.path("images").get(0).path("imageId").asString());
    }

    @Test
    void createForm_withoutImage_stillSaves() throws Exception {
        JsonNode data = postMemoForm("不带图的表单备忘").path("data");
        assertThat(data.path("content").asString()).isEqualTo("不带图的表单备忘");
        assertThat(data.path("images")).isEmpty();
    }

    @Test
    void createForm_imagesOnly_contentEmptyAndTitleIsImageMemo() throws Exception {
        JsonNode data = postMemoForm(null, PNG_1X1).path("data");
        String id = data.path("id").asString();
        // 17.2.2：只有图片没有文字时正文存空串
        assertThat(data.path("content").asString()).isEmpty();
        assertThat(data.path("images")).hasSize(1);
        // 标题存"图片备忘"（文档行）
        JsonNode document = perform(get("/api/v1/documents/" + id), 200).path("data");
        assertThat(document.path("title").asString()).isEqualTo("图片备忘");
    }

    @Test
    void createJson_stillWorks_andCarriesEmptyImages() throws Exception {
        JsonNode data = perform(post(BASE).contentType("application/json")
                .content("{\"content\":\"JSON 收法照旧\"}"), 201).path("data");
        assertThat(data.path("content").asString()).isEqualTo("JSON 收法照旧");
        assertThat(data.path("images")).isEmpty();
    }

    @Test
    void createForm_contentTooLong_returns400() throws Exception {
        var builder = multipart(BASE);
        builder.param("content", "超".repeat(4001));
        JsonNode response = perform(builder, 400);
        assertThat(response.path("code").asString()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void createForm_blankContentWithoutImages_returns400() throws Exception {
        var builder = multipart(BASE);
        builder.param("content", "   ");
        JsonNode response = perform(builder, 400);
        assertThat(response.path("code").asString()).isEqualTo("VALIDATION_FAILED");
    }

    // ---------- 修改：表单收法；JSON 收法照旧 ----------

    @Test
    void updateForm_replacesContent_versionsBump_imagesUntouched() throws Exception {
        JsonNode created = postMemoForm("修改前的正文", PNG_1X1).path("data");
        String id = created.path("id").asString();
        String imageId = created.path("images").get(0).path("imageId").asString();

        var builder = multipart(org.springframework.http.HttpMethod.PUT, BASE + "/" + id);
        builder.param("version", "0");
        builder.param("content", "表单修改后的正文");
        JsonNode updated = perform(builder, 200).path("data");
        assertThat(updated.path("content").asString()).isEqualTo("表单修改后的正文");
        assertThat(updated.path("version").asInt()).isEqualTo(1);
        // 修改接口不带图片：图片原样保留
        assertThat(updated.path("images")).hasSize(1);
        assertThat(updated.path("images").get(0).path("imageId").asString()).isEqualTo(imageId);

        // JSON 修改照旧能走
        JsonNode jsonUpdated = perform(put(BASE + "/" + id).contentType("application/json")
                .content("{\"version\":1,\"content\":\"JSON 修改后的正文\"}"), 200).path("data");
        assertThat(jsonUpdated.path("content").asString()).isEqualTo("JSON 修改后的正文");
        assertThat(jsonUpdated.path("images")).hasSize(1);
    }

    // ---------- 追加、读取、删除一张 ----------

    @Test
    void appendImages_multi_thenReadBytesAndContentType() throws Exception {
        String id = createMemoByJson("追加图片的备忘");
        JsonNode data = appendImages(id, PNG_1X1, JPEG_MIN).path("data");
        assertThat(data.path("images")).hasSize(2);
        assertImageItem(data.path("images").get(0), 1, "image/png", PNG_1X1.length);
        assertImageItem(data.path("images").get(1), 2, "image/jpeg", JPEG_MIN.length);

        // 读取第一张：字节与 Content-Type 和上传的一致
        var result = mockMvc.perform(get(BASE + "/" + id + "/images/"
                        + data.path("images").get(0).path("imageId").asString()).with(nextIp()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(result.getResponse().getContentAsByteArray()).isEqualTo(PNG_1X1);
        assertThat(result.getResponse().getContentType()).isEqualTo("image/png");

        var jpegResult = mockMvc.perform(get(BASE + "/" + id + "/images/"
                        + data.path("images").get(1).path("imageId").asString()).with(nextIp()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(jpegResult.getResponse().getContentAsByteArray()).isEqualTo(JPEG_MIN);
        assertThat(jpegResult.getResponse().getContentType()).isEqualTo("image/jpeg");
    }

    @Test
    void deleteImage_rowAndFileGone_readReturns404() throws Exception {
        JsonNode created = postMemoForm("删除一张图片", PNG_1X1, JPEG_MIN).path("data");
        String id = created.path("id").asString();
        String firstImageId = created.path("images").get(0).path("imageId").asString();
        String storageKey = storageKeyOf(id, firstImageId);
        assertThat(fileStorage.exists(storageKey)).isTrue();

        JsonNode data = deleteImage(id, firstImageId, 200).path("data");
        assertThat(data.path("images")).hasSize(1);
        assertThat(data.path("images").get(0).path("imageId").asString())
                .isEqualTo(created.path("images").get(1).path("imageId").asString());
        assertThat(fileStorage.exists(storageKey)).isFalse();
        readImage(id, firstImageId, 404);
        deleteImage(id, firstImageId, 404);
    }

    @Test
    void imageOfAnotherMemo_returns404() throws Exception {
        JsonNode first = postMemoForm("图片归属-甲", PNG_1X1).path("data");
        String secondId = postMemoForm("图片归属-乙").path("data").path("id").asString();
        String foreignImageId = first.path("images").get(0).path("imageId").asString();
        readImage(secondId, foreignImageId, 404);
        deleteImage(secondId, foreignImageId, 404);
    }

    @Test
    void appendImages_toMissingMemo_returns404() throws Exception {
        var builder = multipart(BASE + "/" + UUID.randomUUID() + "/images");
        builder.file(new MockMultipartFile("images", "a.png", "image/png", PNG_1X1));
        assertThat(perform(builder, 404).path("code").asString()).isEqualTo("NOT_FOUND");
    }

    // ---------- 校验的拒绝路径 ----------

    @Test
    void createForm_declaredJpegButMagicIsText_returns415() throws Exception {
        var builder = multipart(BASE);
        builder.param("content", "伪装的图片");
        builder.file(new MockMultipartFile("images", "伪装.jpg", "image/jpeg",
                "这不是图片的字节".getBytes(StandardCharsets.UTF_8)));
        JsonNode response = perform(builder, 415);
        assertThat(response.path("code").asString()).isEqualTo("UNSUPPORTED_FILE_TYPE");
        assertThat(jdbcClient.sql("SELECT COUNT(*) FROM kb_memo_image").query(Long.class).single())
                .as("提交时拒收：不建记录").isEqualTo(countInTable());
    }

    private long countInTable() {
        return jdbcClient.sql("SELECT COUNT(*) FROM kb_memo_image").query(Long.class).single();
    }

    @Test
    void appendImages_overPerMemoLimit_returns400() throws Exception {
        String id = createMemoByJson("张数上限的备忘");
        byte[][] tenImages = new byte[10][];
        for (int i = 0; i < 10; i++) {
            tenImages[i] = JPEG_MIN;
        }
        var builder = multipart(BASE + "/" + id + "/images");
        for (int i = 0; i < 10; i++) {
            builder.file(new MockMultipartFile("images", "图" + i + ".jpg", "image/jpeg", tenImages[i]));
        }
        JsonNode response = perform(builder, 400);
        assertThat(response.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.path("details").get(0).path("field").asString()).isEqualTo("images");
        assertThat(countByDocument(id)).isZero();
    }

    private long countByDocument(String memoId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM kb_memo_image WHERE document_id = :id")
                .param("id", UUID.fromString(memoId))
                .query(Long.class).single();
    }

    // ---------- 删除备忘 / 强制删除知识库 / 尽力删除失败 ----------

    @Test
    void deleteMemo_removesImageRowsAndFiles_endpointsReturn404() throws Exception {
        JsonNode created = postMemoForm("删备忘连图片", PNG_1X1, JPEG_MIN).path("data");
        String id = created.path("id").asString();
        String imageId = created.path("images").get(0).path("imageId").asString();
        String storageKey = storageKeyOf(id, imageId);
        assertThat(fileStorage.exists(storageKey)).isTrue();

        perform(delete(BASE + "/" + id), 200);
        assertThat(fileStorage.exists(storageKey)).isFalse();
        readImage(id, imageId, 404);
        assertThat(countByDocument(id)).isZero();
    }

    @Test
    void forceDeleteCategory_collectsMemoImageKeys_filesDeleted() throws Exception {
        String categoryId = categoryName("强删连图片-" + UUID.randomUUID().toString().substring(0, 8));
        var builder = multipart(BASE);
        builder.param("content", "强删知识库的带图备忘");
        builder.param("categoryId", categoryId);
        builder.file(new MockMultipartFile("images", "a.png", "image/png", PNG_1X1));
        String memoId = perform(builder, 201).path("data").path("id").asString();
        String imageId = getMemo(memoId).path("data").path("images").get(0).path("imageId").asString();
        String storageKey = storageKeyOf(memoId, imageId);
        assertThat(fileStorage.exists(storageKey)).isTrue();

        perform(delete("/api/v1/categories/" + categoryId).param("force", "true")
                .param("confirmation", impactToken("/api/v1/categories/" + categoryId)), 200);
        assertThat(fileStorage.exists(storageKey)).isFalse();
        perform(get(BASE + "/" + memoId), 404);
    }

    @Test
    void bestEffortFileDeleteFailure_doesNotFailMemoDelete() throws Exception {
        JsonNode created = postMemoForm("尽力删除失败不报错", PNG_1X1).path("data");
        String id = created.path("id").asString();
        String imageId = created.path("images").get(0).path("imageId").asString();
        String storageKey = storageKeyOf(id, imageId);
        Path filePath = Path.of("target/test-uploads", storageKey).toAbsolutePath().normalize();
        assertThat(Files.exists(filePath)).isTrue();

        // 把文件换成同名非空目录：deleteIfExists 对非空目录必失败（确定性的失败模拟，跨平台），
        // 尽力删除吞掉失败（只记 warning），删除备忘照常成功、图片接口照常 404
        Files.delete(filePath);
        Files.createDirectory(filePath);
        Files.createFile(filePath.resolve("占位"));
        perform(delete(BASE + "/" + id), 200);
        assertThat(Files.exists(filePath)).as("非空目录删不掉（尽力删除失败被吞掉）").isTrue();
        readImage(id, imageId, 404);
        // 收尾：把残留的目录删掉，测试不留垃圾
        Files.delete(filePath.resolve("占位"));
        Files.delete(filePath);
        assertThat(Files.exists(filePath)).isFalse();
    }

    @Test
    void updateValidityAndInvalidate_responsesCarryImages() throws Exception {
        JsonNode created = postMemoForm("有效期响应带图", PNG_1X1).path("data");
        String id = created.path("id").asString();
        JsonNode validity = perform(put(BASE + "/" + id + "/validity").contentType("application/json")
                .content("{}"), 200).path("data");
        assertThat(validity.path("images")).hasSize(1);
        JsonNode invalidated = perform(post(BASE + "/" + id + "/invalidate"), 200).path("data");
        assertThat(invalidated.path("images")).hasSize(1);
    }

    // ---------- 追加：只有图片的备忘允许空正文修改（17.4.1「规则同保存」） ----------

    @Test
    void updateForm_emptyContent_onImageOnlyMemo_succeedsAndIngestsReady() throws Exception {
        String id = postMemoForm(null, PNG_1X1).path("data").path("id").asString();
        var builder = multipart(org.springframework.http.HttpMethod.PUT, BASE + "/" + id);
        builder.param("version", "0");
        builder.param("content", "");
        JsonNode data = perform(builder, 200).path("data");
        assertThat(data.path("content").asString()).isEmpty();
        assertThat(data.path("version").asInt()).isEqualTo(1);
        assertThat(data.path("images")).hasSize(1);
        // 入库按 17.5.1 的既有例外：正文空、图片文字也空——不写切片、置为完成，不标失败
        awaitReady(id);
        JsonNode after = getMemo(id).path("data");
        assertThat(after.path("processingStatus").asString()).isEqualTo("READY");
        assertThat(after.path("chunkCount").asLong()).isZero();
        assertThat(after.path("errorCode").isNull()).isTrue();
    }

    @Test
    void updateJson_emptyContent_onImageOnlyMemo_succeeds() throws Exception {
        String id = postMemoForm(null, PNG_1X1).path("data").path("id").asString();
        JsonNode data = perform(put(BASE + "/" + id).contentType("application/json")
                .content("{\"version\":0,\"content\":\"\"}"), 200).path("data");
        assertThat(data.path("content").asString()).isEmpty();
        assertThat(data.path("version").asInt()).isEqualTo(1);
        assertThat(data.path("images")).hasSize(1);
    }

    @Test
    void update_emptyContent_onMemoWithoutImages_returns400_bothAccepts() throws Exception {
        String id = createMemoByJson("没有图片的备忘空正文修改");
        JsonNode json = perform(put(BASE + "/" + id).contentType("application/json")
                .content("{\"version\":0,\"content\":\"\"}"), 400);
        assertThat(json.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        var builder = multipart(org.springframework.http.HttpMethod.PUT, BASE + "/" + id);
        builder.param("version", "0");
        builder.param("content", "");
        JsonNode form = perform(builder, 400);
        assertThat(form.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        // 备忘原样：版本号没被递增、正文没变
        assertThat(getMemo(id).path("data").path("version").asInt()).isZero();
    }

    /** 第二批接入入库后，备忘保存/修改后异步入库，轮询等它到 READY（10 秒上限）。 */
    private void awaitReady(String memoId) throws Exception {
        java.time.Instant deadline = java.time.Instant.now().plusSeconds(10);
        while (!"READY".equals(perform(get("/api/v1/documents/" + memoId), 200)
                .path("data").path("status").asString())) {
            if (java.time.Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("memo not READY in 10s");
            }
            Thread.sleep(100);
        }
    }
}
