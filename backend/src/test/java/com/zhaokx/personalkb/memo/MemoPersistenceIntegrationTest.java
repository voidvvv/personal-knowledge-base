package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.memo.application.MemoPresetCategoryTask;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 17.12.1 持久层（本批）：修改提交的那一刻旧切片消失；级联删除的三种情形（17.2.1 的表）；
 * 预置库被删以后重启能自动重建（17.2.3）；备忘记在别的库时，删掉预置库不影响它。
 * 测试对预置库的操纵都会在结尾自我修复（重建预置库），不给同一测试库上的其他用例留残留。
 */
class MemoPersistenceIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PRESET_ID = "9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e";
    private static final java.util.concurrent.atomic.AtomicInteger IP_COUNTER =
            new java.util.concurrent.atomic.AtomicInteger(3000);

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private MemoPresetCategoryTask presetCategoryTask;

    @Autowired
    private com.zhaokx.personalkb.memo.domain.MemoRepository memoRepository;

    private RequestPostProcessor nextIp() {
        String ip = "10.13." + IP_COUNTER.getAndIncrement() + ".5";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private String createMemoViaApi(String content, String categoryId) throws Exception {
        String body = categoryId == null
                ? "{\"content\":\"" + content + "\"}"
                : "{\"content\":\"" + content + "\",\"categoryId\":\"" + categoryId + "\"}";
        var result = mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/memos")
                        .with(nextIp())
                        .contentType("application/json").content(body))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(201))
                .andReturn();
        JsonNode response = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return response.path("data").path("id").asString();
    }

    private String createCategoryViaApi(String name) throws Exception {
        var result = mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/categories")
                        .with(nextIp())
                        .contentType("application/json")
                        .content("{\"name\":\"" + name + "\",\"description\":\"持久层测试库描述\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(201))
                .andReturn();
        JsonNode response = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return response.path("data").path("id").asString();
    }

    private long count(String sql) {
        Long value = jdbcClient.sql(sql).query(Long.class).single();
        return value == null ? 0 : value;
    }

    // ---------- docs/05 §2.9（评审批次）：修改提交后最后已发布切片继续服务 ----------

    @Test
    @SuppressWarnings("checkstyle:MethodLength")
    void update_keepsLastPublishedChunksUntilBackgroundSwitch() throws Exception {
        String categoryId = createCategoryViaApi("持久层-旧切片-" + UUID.randomUUID().toString().substring(0, 8));
        // 直接种一条 READY 的备忘（不经接口，避免后台入库与“旧切片还在”的断言抢跑）
        UUID docId = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status,
                    char_count, chunk_count, published_ingest_revision, ingest_revision)
                VALUES (:id, :categoryId, 'MEMO', '修改前正文', 'READY', 5, 1, 0, 0)
                """)
                .param("id", docId)
                .param("categoryId", UUID.fromString(categoryId))
                .update();
        jdbcClient.sql("INSERT INTO kb_memo (document_id, content) VALUES (:id, '修改前正文')")
                .param("id", docId).update();
        String memoId = docId.toString();
        jdbcClient.sql("""
                INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path,
                    content, char_count, embedding, embedding_model, ingest_revision)
                VALUES (:id, :documentId, :categoryId, 0, NULL, '修改前正文', 5,
                        CAST(:embedding AS vector), 'test-model', 0)
                """)
                .param("id", UUID.randomUUID())
                .param("documentId", docId)
                .param("categoryId", UUID.fromString(categoryId))
                .param("embedding", randomVectorLiteral())
                .update();
        assertThat(count("SELECT count(*) FROM kb_chunk WHERE document_id = '" + memoId + "'")).isEqualTo(1);

        // 只走修改事务（不触发异步入队）：文档置回待处理、入库代号加一，但旧切片不删
        assertThat(memoRepository.updateDocumentRowForMemoEdit(docId, "修改后正文", 0)).isTrue();
        memoRepository.updateBody(docId, "修改后正文", null, null, null, null);
        assertThat(count("SELECT count(*) FROM kb_chunk WHERE document_id = '" + memoId
                + "' AND ingest_revision = 0")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM kb_document WHERE id = '" + memoId
                + "' AND published_ingest_revision = 0 AND ingest_revision = 1")).isEqualTo(1);

        // 新版本完成后由后台原子切换（这里直接模拟：旧切片删、新切片按新代号写入、发布新代号）
        jdbcClient.sql("DELETE FROM kb_chunk WHERE document_id = :id").param("id", docId).update();
        jdbcClient.sql("""
                INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path,
                    content, char_count, embedding, embedding_model, ingest_revision)
                VALUES (:id, :documentId, :categoryId, 0, NULL, '修改后正文', 5,
                        CAST(:embedding AS vector), 'test-model', 1)
                """)
                .param("id", UUID.randomUUID())
                .param("documentId", docId)
                .param("categoryId", UUID.fromString(categoryId))
                .param("embedding", randomVectorLiteral())
                .update();
        jdbcClient.sql("""
                UPDATE kb_document SET status = 'READY', published_ingest_revision = 1
                WHERE id = :id
                """).param("id", docId).update();
        assertThat(count("SELECT count(*) FROM kb_chunk k JOIN kb_document d ON d.id = k.document_id"
                + " WHERE k.document_id = '" + memoId + "' AND k.ingest_revision = d.published_ingest_revision"))
                .isEqualTo(1);
        JsonNode updated = JSON.readTree(mockMvc.perform(MockMvcRequestBuilders
                        .get("/api/v1/memos/" + memoId).with(nextIp()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(200))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(updated.path("data").path("content").asString()).isEqualTo("修改后正文");
    }

    private static String randomVectorLiteral() {
        StringBuilder literal = new StringBuilder("[");
        for (int i = 0; i < 1024; i++) {
            if (i > 0) {
                literal.append(",");
            }
            literal.append("0.01");
        }
        return literal.append("]").toString();
    }

    // ---------- docs/05 §2.1：归档与显式清除正文 ----------

    @Test
    void archive_deleteMemo_keepsRowsAndHidesFromRetrieval() throws Exception {
        String categoryId = createCategoryViaApi("归档-删备忘-" + UUID.randomUUID().toString().substring(0, 8));
        String memoId = createMemoViaApi("归档保留的备忘", categoryId);
        jdbcClient.sql("INSERT INTO kb_document_text (document_id, content) VALUES (:id, :content)")
                .param("id", UUID.fromString(memoId))
                .param("content", "归档保留的备忘")
                .update();
        jdbcClient.sql("""
                INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path,
                    content, char_count, embedding, embedding_model)
                VALUES (:id, :documentId, :categoryId, 0, NULL, '归档保留的备忘', 7, CAST(:embedding AS vector), 'test-model')
                """)
                .param("id", UUID.randomUUID())
                .param("documentId", UUID.fromString(memoId))
                .param("categoryId", UUID.fromString(categoryId))
                .param("embedding", randomVectorLiteral())
                .update();

        mockMvc.perform(MockMvcRequestBuilders.delete("/api/v1/memos/" + memoId).with(nextIp()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(200));

        // 软删除：行、正文、切片都还在，但 archived_at 非空，列表默认不显示
        assertThat(count("SELECT count(*) FROM kb_memo WHERE document_id = '" + memoId
                + "' AND archived_at IS NOT NULL")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM kb_document WHERE id = '" + memoId + "'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM kb_chunk WHERE document_id = '" + memoId + "'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM kb_document_text WHERE document_id = '" + memoId + "'")).isEqualTo(1);
    }

    @Test
    void purge_deleteMemo_clearsContentAndChunksButKeepsTombstone() throws Exception {
        String categoryId = createCategoryViaApi("清除-删备忘-" + UUID.randomUUID().toString().substring(0, 8));
        String memoId = createMemoViaApi("需要彻底清除的内容", categoryId);
        jdbcClient.sql("INSERT INTO kb_document_text (document_id, content) VALUES (:id, :content)")
                .param("id", UUID.fromString(memoId))
                .param("content", "需要彻底清除的内容")
                .update();
        jdbcClient.sql("""
                INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path,
                    content, char_count, embedding, embedding_model)
                VALUES (:id, :documentId, :categoryId, 0, NULL, '需要彻底清除的内容', 9, CAST(:embedding AS vector), 'test-model')
                """)
                .param("id", UUID.randomUUID())
                .param("documentId", UUID.fromString(memoId))
                .param("categoryId", UUID.fromString(categoryId))
                .param("embedding", randomVectorLiteral())
                .update();

        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/memos/" + memoId + "/purge").with(nextIp()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(200));

        assertThat(count("SELECT count(*) FROM kb_memo WHERE document_id = '" + memoId
                + "' AND purged_at IS NOT NULL AND content = ''")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM kb_chunk WHERE document_id = '" + memoId + "'")).isZero();
        assertThat(count("SELECT count(*) FROM kb_document_text WHERE document_id = '" + memoId
                + "' AND content = ''")).isEqualTo(1);
    }

    @Test
    void cascade_forceDeleteCategory_removesMemosToo() throws Exception {
        String categoryId = createCategoryViaApi("级联-删库-" + UUID.randomUUID().toString().substring(0, 8));
        String memoId = createMemoViaApi("随库删除的备忘", categoryId);
        jdbcClient.sql("DELETE FROM kb_category WHERE id = :id")
                .param("id", UUID.fromString(categoryId))
                .update();
        assertThat(count("SELECT count(*) FROM kb_document WHERE id = '" + memoId + "'")).isZero();
        assertThat(count("SELECT count(*) FROM kb_memo WHERE document_id = '" + memoId + "'")).isZero();
    }

    @Test
    void cascade_deleteSession_leavesMemosUntouched() throws Exception {
        String categoryId = createCategoryViaApi("级联-删会话-" + UUID.randomUUID().toString().substring(0, 8));
        String memoId = createMemoViaApi("会话删除不受影响的备忘", categoryId);
        UUID sessionId = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO chat_session (id, title) VALUES (:id, '级联测试会话')")
                .param("id", sessionId)
                .update();
        jdbcClient.sql("""
                INSERT INTO chat_session_category (session_id, category_id) VALUES (:sessionId, :categoryId)
                """)
                .param("sessionId", sessionId)
                .param("categoryId", UUID.fromString(categoryId))
                .update();
        jdbcClient.sql("DELETE FROM chat_session WHERE id = :id")
                .param("id", sessionId)
                .update();
        assertThat(count("SELECT count(*) FROM kb_memo WHERE document_id = '" + memoId + "'")).isEqualTo(1);
    }

    // ---------- 17.2.3 预置库：被删后重建、名称占用、别的库不受影响 ----------

    @Test
    void presetCategory_rebuiltWhenDeleted() throws Exception {
        jdbcClient.sql("DELETE FROM kb_category WHERE id = :id")
                .param("id", UUID.fromString(PRESET_ID))
                .update();
        assertThat(presetCategoryTask.runOnce()).isTrue();
        assertThat(count("SELECT count(*) FROM kb_category WHERE id = '" + PRESET_ID + "'")).isEqualTo(1);
    }

    @Test
    void presetCategory_nameOccupied_rebuildFails_startupContinues() throws Exception {
        jdbcClient.sql("DELETE FROM kb_category WHERE id = :id")
                .param("id", UUID.fromString(PRESET_ID))
                .update();
        // 名称被别的库占用（直接插库，绕过 API 的查重语义差异）
        UUID occupyingId = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO kb_category (id, name, description, version) VALUES (:id, '备忘', '占位', 0)")
                .param("id", occupyingId)
                .update();
        boolean rebuilt = presetCategoryTask.runOnce();
        assertThat(rebuilt).isFalse();
        assertThat(count("SELECT count(*) FROM kb_category WHERE id = '" + PRESET_ID + "'")).isZero();
        // 自我修复：撤掉占用者再重建，不留残留给其他用例
        jdbcClient.sql("DELETE FROM kb_category WHERE id = :id")
                .param("id", occupyingId)
                .update();
        presetCategoryTask.runOnce();
        assertThat(count("SELECT count(*) FROM kb_category WHERE id = '" + PRESET_ID + "'")).isEqualTo(1);
    }

    @Test
    void presetCategory_deleteDoesNotAffectMemosInOtherCategories() throws Exception {
        String categoryId = createCategoryViaApi("级联-别的库-" + UUID.randomUUID().toString().substring(0, 8));
        String memoId = createMemoViaApi("记在别的库的备忘", categoryId);
        jdbcClient.sql("DELETE FROM kb_category WHERE id = :id")
                .param("id", UUID.fromString(PRESET_ID))
                .update();
        assertThat(count("SELECT count(*) FROM kb_memo WHERE document_id = '" + memoId + "'")).isEqualTo(1);
        // 自我修复：重建预置库，不给其他用例留残留
        assertThat(presetCategoryTask.runOnce()).isTrue();
        assertThat(count("SELECT count(*) FROM kb_category WHERE id = '" + PRESET_ID + "'")).isEqualTo(1);
    }
}
