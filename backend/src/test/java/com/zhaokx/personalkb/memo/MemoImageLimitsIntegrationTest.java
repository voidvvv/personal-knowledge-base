package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.TestcontainersConfiguration;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 20.5 上传校验的边界（单张大小、张数、磁盘空间）：用一组收紧的配置值逐条拒绝。
 * 校验顺序：单张校验（空/大小/类型）→ 张数 → 空间 → 落盘，所以 413、400、507 各自可达。
 */
@SpringBootTest(properties = {
        "app.ingest.inspection-interval-ms=3600000",
        "app.category.embedding-backfill-initial-delay-ms=3600000",
        "app.memo.preset-category-initial-delay-ms=3600000",
        "app.storage.local-dir=target/test-uploads-limits",
        "app.memo.image-max-bytes=64",
        "app.memo.max-images-per-memo=2",
        "app.memo.image-min-free-bytes=9223372036854775807"
})
@AutoConfigureMockMvc
@ActiveProfiles("mock")
@Import(TestcontainersConfiguration.class)
class MemoImageLimitsIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/v1/memos";
    private static final AtomicInteger IP_COUNTER = new AtomicInteger(4000);

    /** 最小 JPEG 魔数（12 字节，Tika 按 SOI 识别为 image/jpeg）。 */
    private static final byte[] JPEG_MIN = {
        (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 0x4A, 0x46,
        0x49, 0x46, 0x00, 0x01
    };

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbcClient;

    private RequestPostProcessor nextIp() {
        String ip = "10.17." + IP_COUNTER.getAndIncrement() + ".5";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private JsonNode postMemoByForm(String content) throws Exception {
        var result = mockMvc.perform(multipart(BASE)
                        .param("content", content).with(nextIp()))
                .andExpect(status().is(201))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode appendImages(String memoId, byte[]... images) throws Exception {
        var builder = multipart(BASE + "/" + memoId + "/images");
        for (byte[] image : images) {
            builder.file(new MockMultipartFile("images", "图.jpg", "image/jpeg", image));
        }
        var result = mockMvc.perform(builder.with(nextIp()))
                .andExpect(status().is(400))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void overSingleImageSize_returns413() throws Exception {
        String memoId = postMemoByForm("单张超限").path("data").path("id").asString();
        byte[] oversized = new byte[65];
        System.arraycopy(JPEG_MIN, 0, oversized, 0, JPEG_MIN.length);
        var builder = multipart(BASE + "/" + memoId + "/images");
        builder.file(new MockMultipartFile("images", "大图.jpg", "image/jpeg", oversized));
        var result = mockMvc.perform(builder.with(nextIp()))
                .andExpect(status().is(413))
                .andReturn();
        JsonNode response = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(response.path("code").asString()).isEqualTo("FILE_TOO_LARGE");
        assertThat(countByDocument(memoId)).isZero();
    }

    @Test
    void overPerMemoCount_returns400() throws Exception {
        String memoId = postMemoByForm("张数超限").path("data").path("id").asString();
        JsonNode response = appendImages(memoId, JPEG_MIN, JPEG_MIN, JPEG_MIN);
        assertThat(response.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.path("details").get(0).path("field").asString()).isEqualTo("images");
        assertThat(countByDocument(memoId)).isZero();
    }

    @Test
    void belowMinFreeBytes_returns507() throws Exception {
        String memoId = postMemoByForm("空间不足").path("data").path("id").asString();
        var builder = multipart(BASE + "/" + memoId + "/images");
        builder.file(new MockMultipartFile("images", "图.jpg", "image/jpeg", JPEG_MIN));
        var result = mockMvc.perform(builder.with(nextIp()))
                .andExpect(status().is(507))
                .andReturn();
        JsonNode response = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(response.path("code").asString()).isEqualTo("STORAGE_FULL");
        assertThat(response.path("message").asString()).isEqualTo("服务器存储空间不足");
        // 不建记录、不留半截文件
        assertThat(countByDocument(memoId)).isZero();
    }

    private long countByDocument(String memoId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM kb_memo_image WHERE document_id = :id")
                .param("id", java.util.UUID.fromString(memoId))
                .query(Long.class).single();
    }
}
