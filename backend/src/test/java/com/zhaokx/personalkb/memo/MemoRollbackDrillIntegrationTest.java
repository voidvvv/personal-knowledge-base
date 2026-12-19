package com.zhaokx.personalkb.memo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.TestcontainersConfiguration;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 17.2.5 第三步：回退块在本地测试库上演练（单独的测试，独立容器，不在共享测试库上留后果）。
 * 两个用例按序执行：先验"有备忘且未确认时被拦下、整块回滚"，再验"确认后能拆干净、
 * 已有的文档、切片、对话、令牌数据一行不动"。确认回退的那个用例故意放在最后，
 * 因为它拆掉的就是本容器的库结构。
 */
@SpringBootTest(properties = {
        "app.memo.rollback-drill-isolation=on",
        "app.ingest.inspection-interval-ms=3600000",
        "app.category.embedding-backfill-initial-delay-ms=3600000",
        "app.memo.preset-category-initial-delay-ms=3600000",
        "app.storage.local-dir=target/test-uploads-rollback"
})
@AutoConfigureMockMvc
@ActiveProfiles("mock")
@Import(TestcontainersConfiguration.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MemoRollbackDrillIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PRESET_ID = "9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e";
    private static final AtomicInteger IP_COUNTER = new AtomicInteger(5000);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DataSource dataSource;

    private RequestPostProcessor nextIp() {
        String ip = "10.15." + IP_COUNTER.getAndIncrement() + ".5";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private String createMemo(String content) throws Exception {
        var result = mockMvc.perform(post("/api/v1/memos").with(nextIp())
                        .contentType("application/json").content("{\"content\":\"" + content + "\"}"))
                .andExpect(status().is(201))
                .andReturn();
        JsonNode response = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return response.path("data").path("id").asString();
    }

    /** 种一份"已有的"数据：上传文档、切片、解析文本、会话、消息、引用快照、MCP 令牌。 */
    private void seedExistingData() {
        UUID categoryId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        UUID chunkId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("BEGIN");
            st.execute("INSERT INTO kb_category (id, name, description, version) VALUES ('" + categoryId
                    + "', '回退演练库', '回退演练用知识库', 0)");
            st.execute("INSERT INTO kb_document (id, category_id, source_type, title, status,"
                    + " file_name, storage_key, content_sha256) VALUES ('" + documentId + "', '" + categoryId
                    + "', 'UPLOAD', '回退演练文档', 'READY', 'drill.txt', 'drill/" + documentId + "', 'drill')");
            st.execute("INSERT INTO kb_document_text (document_id, content) VALUES ('" + documentId
                    + "', '回退演练正文')");
            st.execute("INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path,"
                    + " content, char_count, embedding, embedding_model) VALUES ('" + chunkId + "', '"
                    + documentId + "', '" + categoryId + "', 0, NULL, '回退演练正文', 6,"
                    + " '" + vectorLiteral() + "', 'drill-model')");
            st.execute("INSERT INTO chat_session (id, title) VALUES ('" + sessionId
                    + "', '回退演练会话')");
            st.execute("INSERT INTO chat_session_category (session_id, category_id) VALUES ('"
                    + sessionId + "', '" + categoryId + "')");
            st.execute("INSERT INTO chat_message (id, session_id, role, content, status) VALUES ('"
                    + messageId + "', '" + sessionId + "', 'ASSISTANT', '回退演练回答', 'COMPLETE')");
            st.execute("INSERT INTO chat_citation (message_id, rank, chunk_id, document_id, document_title,"
                    + " chunk_index, content, similarity) VALUES ('" + messageId + "', 1, '" + chunkId
                    + "', '" + documentId + "', '回退演练文档', 0, '回退演练正文', 0.9)");
            st.execute("INSERT INTO kb_mcp_token (id, token_hash, label) VALUES ('" + tokenId
                    + "', '" + "a".repeat(64) + "', '回退演练令牌')");
            st.execute("COMMIT");
        } catch (SQLException ex) {
            throw new IllegalStateException("种入已有数据失败", ex);
        }
    }

    private static String vectorLiteral() {
        StringBuilder literal = new StringBuilder("[");
        for (int i = 0; i < 1024; i++) {
            if (i > 0) {
                literal.append(",");
            }
            literal.append("0.2");
        }
        return literal.append("]").toString();
    }

    /** 17.2.5 第三步的回退块（示意脚本原样），guard 开关可换。 */
    @SuppressWarnings("checkstyle:MethodLength")
    private static String rollbackScript(boolean confirmed) {
        return """
                BEGIN;
                DO $guard$
                DECLARE
                    memo_count bigint;
                    v_confirmed boolean := %s;
                    v_wiki_confirmed boolean := false;
                BEGIN
                    IF to_regclass('wiki_policy') IS NOT NULL THEN
                        IF NOT v_wiki_confirmed AND EXISTS (SELECT 1 FROM wiki_policy) THEN
                            RAISE EXCEPTION '存在 Wiki 数据。请先备份并确认 Wiki 回退';
                        END IF;
                    END IF;
                    IF to_regclass('kb_memo') IS NOT NULL THEN
                        SELECT COUNT(*) INTO memo_count FROM kb_memo;
                        IF memo_count > 0 AND NOT v_confirmed THEN
                            RAISE EXCEPTION '库里有备忘，回退会把它全部删掉，未确认整块回滚';
                        END IF;
                    END IF;
                END
                $guard$;
                -- This destructive drill is scoped to the disposable container with no revision activity.
                DO $$ BEGIN
                    IF EXISTS (SELECT 1 FROM kb_file_revision WHERE revision > 1)
                        OR EXISTS (SELECT 1 FROM kb_file_attempt)
                        OR EXISTS (SELECT 1 FROM wiki_file_mapping) THEN
                        RAISE EXCEPTION '存在修订数据，拒绝旧版演练';
                    END IF;
                END $$;
                DROP TRIGGER upload_citation_cleanup ON kb_document;
                DROP FUNCTION scrub_deleted_upload();
                DROP VIEW kb_chat_file_source;
                DROP TABLE wiki_file_mapping;
                DROP TRIGGER IF EXISTS wiki_document_update ON kb_document;
                DROP TRIGGER IF EXISTS wiki_document_delete ON kb_document;
                DROP VIEW IF EXISTS wiki_visible_issue;
                DROP VIEW IF EXISTS wiki_visible_change;
                DROP VIEW IF EXISTS wiki_visible_link;
                DROP VIEW IF EXISTS wiki_visible_evidence;
                DROP VIEW IF EXISTS wiki_visible_page;
                DROP TABLE IF EXISTS wiki_chat_capture;
                DROP TABLE IF EXISTS wiki_link;
                DROP TABLE IF EXISTS wiki_evidence;
                DROP TABLE IF EXISTS wiki_version;
                DROP TABLE IF EXISTS wiki_task;
                DROP TABLE IF EXISTS wiki_page;
                DROP TABLE IF EXISTS wiki_lint_run;
                DROP TABLE IF EXISTS wiki_policy;
                DROP FUNCTION IF EXISTS wiki_document_changed();
                DROP FUNCTION IF EXISTS wiki_rebase_document(uuid, integer);
                DROP FUNCTION IF EXISTS wiki_purge_document(uuid);
                DELETE FROM kb_category WHERE id = '%s';
                DELETE FROM kb_document WHERE source_type = 'MEMO';
                SET CONSTRAINTS ALL IMMEDIATE;
                DROP FUNCTION IF EXISTS delete_memo_document(uuid);
                DROP TABLE IF EXISTS kb_deleted_memo_fact;
                DROP TABLE IF EXISTS kb_deleted_memo;
                DROP TABLE IF EXISTS kb_memo_fact_revision;
                DROP TABLE IF EXISTS kb_memo_fact;
                DROP TABLE IF EXISTS kb_memo_revision;
                ALTER TABLE chat_message DROP COLUMN IF EXISTS reply_to_message_id;
                ALTER TABLE chat_citation DROP COLUMN IF EXISTS recorded_at;
                ALTER TABLE chat_citation DROP COLUMN IF EXISTS source_type;
                ALTER TABLE kb_document DROP COLUMN IF EXISTS published_ingest_revision;
                ALTER TABLE kb_document DROP COLUMN IF EXISTS published_title;
                ALTER TABLE kb_document DROP COLUMN IF EXISTS published_version;
                ALTER TABLE kb_document DROP COLUMN IF EXISTS published_memo_kind;
                ALTER TABLE kb_document DROP COLUMN IF EXISTS published_memo_valid_from;
                ALTER TABLE kb_document DROP COLUMN IF EXISTS published_memo_valid_until;
                ALTER TABLE kb_document DROP COLUMN IF EXISTS published_memo_occurred_at;
                ALTER TABLE kb_memo DROP COLUMN IF EXISTS occurred_at;
                ALTER TABLE kb_chunk DROP COLUMN IF EXISTS ingest_revision;
                ALTER TABLE kb_document DROP COLUMN IF EXISTS ingest_revision;
                ALTER TABLE kb_document DROP CONSTRAINT IF EXISTS ck_document_source_type;
                ALTER TABLE kb_document ADD CONSTRAINT ck_document_source_type
                    CHECK (source_type IN ('UPLOAD', 'WEB'));
                DROP TABLE IF EXISTS kb_memo;
                DROP TABLE IF EXISTS kb_memo_image;
                DELETE FROM flyway_schema_history WHERE version IN
                    ('7', '8', '9', '10', '11', '12', '13', '14', '15', '16', '17', '18', '19', '20');
                COMMIT;
                """.formatted(confirmed, PRESET_ID);
    }

    private int countVia(Statement st, String sql) throws SQLException {
        var rs = st.executeQuery(sql);
        rs.next();
        return rs.getInt(1);
    }

    @Test
    @Order(1)
    void guardBlocksRollback_whenMemosExistAndNotConfirmed() throws Exception {
        createMemo("回退演练备忘一");
        createMemo("回退演练备忘二");
        seedExistingData();

        long memoCount = countSql("SELECT count(*) FROM kb_memo");
        assertThat(memoCount).isGreaterThanOrEqualTo(2);

        boolean blocked;
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            try {
                st.execute(rollbackScript(false));
                blocked = false;
            } catch (SQLException ex) {
                blocked = true;
                try {
                    st.execute("ROLLBACK");
                } catch (SQLException cleanupFailure) {
                    // 归还连接池前的清理，失败也继续断言
                }
            }
        }
        assertThat(blocked).isTrue();

        // 整块回滚：备忘、预置库、结构、Flyway 历史都原样
        assertThat(countSql("SELECT count(*) FROM kb_memo")).isEqualTo(memoCount);
        assertThat(countSql("SELECT count(*) FROM kb_category WHERE id = '" + PRESET_ID + "'")).isEqualTo(1);
        assertThat(countSql("SELECT count(*) FROM flyway_schema_history"
                + " WHERE version IN ('7','8','9','10','11','12','13','14','15','16','17','18','19','20')"))
                .isEqualTo(14);
        assertThat(countSql("SELECT count(*) FROM information_schema.columns"
                + " WHERE table_name = 'chat_citation' AND column_name = 'source_type'")).isEqualTo(1);
        assertThat(countSql("SELECT count(*) FROM information_schema.columns"
                + " WHERE table_name = 'kb_document' AND column_name = 'ingest_revision'")).isEqualTo(1);
    }

    private long countSql(String sql) {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            var rs = st.executeQuery(sql);
            rs.next();
            return rs.getLong(1);
        } catch (SQLException ex) {
            throw new IllegalStateException("计数查询失败: " + sql, ex);
        }
    }

    @Test
    @Order(2)
    @SuppressWarnings("checkstyle:MethodLength")
    void confirmedRollbackRemovesMemoStructures_existingDataUntouched() throws Exception {
        long uploadDocCount = countSql("SELECT count(*) FROM kb_document WHERE source_type = 'UPLOAD'");
        long chunkCount = countSql("SELECT count(*) FROM kb_chunk k JOIN kb_document d ON d.id = k.document_id"
                + " WHERE d.source_type <> 'MEMO'");
        long sessionCount = countSql("SELECT count(*) FROM chat_session");
        long messageCount = countSql("SELECT count(*) FROM chat_message");
        long citationCount = countSql("SELECT count(*) FROM chat_citation");
        long tokenCount = countSql("SELECT count(*) FROM kb_mcp_token");
        long nonPresetCategoryCount =
                countSql("SELECT count(*) FROM kb_category WHERE id <> '" + PRESET_ID + "'");

        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute(rollbackScript(true));
        }

        assertThat(countSql("SELECT count(*) FROM information_schema.tables WHERE table_name = 'wiki_page'")).isZero();
        // 备忘侧拆干净
        assertThat(countSql("SELECT count(*) FROM information_schema.tables"
                + " WHERE table_name = 'kb_memo'")).isZero();
        assertThat(countSql("SELECT count(*) FROM kb_document WHERE source_type = 'MEMO'")).isZero();
        assertThat(countSql("SELECT count(*) FROM kb_category WHERE id = '" + PRESET_ID + "'")).isZero();
        assertThat(countSql("SELECT count(*) FROM information_schema.columns"
                + " WHERE table_name = 'chat_citation' AND column_name IN ('source_type','recorded_at')")).isZero();
        assertThat(countSql("SELECT count(*) FROM information_schema.columns"
                + " WHERE table_name = 'kb_document' AND column_name = 'ingest_revision'")).isZero();
        assertThat(countSql("SELECT count(*) FROM information_schema.columns"
                + " WHERE table_name = 'kb_document' AND column_name = 'published_ingest_revision'")).isZero();
        assertThat(countSql("SELECT count(*) FROM information_schema.tables"
                + " WHERE table_name IN ('kb_memo_fact','kb_memo_fact_revision','kb_memo_revision')")).isZero();
        // V18（20.5）：图片表拆干净，Flyway 历史行一起清
        assertThat(countSql("SELECT count(*) FROM information_schema.tables"
                + " WHERE table_name = 'kb_memo_image'")).isZero();
        assertThat(countSql("SELECT count(*) FROM information_schema.columns"
                + " WHERE table_name = 'chat_message' AND column_name = 'reply_to_message_id'")).isZero();
        assertThat(countSql("SELECT count(*) FROM flyway_schema_history"
                + " WHERE version IN ('7','8','9','10','11','12','13','14','15','16','17','18','19','20')")).isZero();
        // 约束收回到 UPLOAD/WEB
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            var rs = st.executeQuery("SELECT pg_get_constraintdef(oid) FROM pg_constraint"
                    + " WHERE conname = 'ck_document_source_type'");
            rs.next();
            String definition = rs.getString(1);
            assertThat(definition).contains("UPLOAD").contains("WEB").doesNotContain("MEMO");
        }
        // 已有的文档、切片、对话、令牌数据一行不动
        assertThat(countSql("SELECT count(*) FROM kb_document WHERE source_type = 'UPLOAD'")).isEqualTo(uploadDocCount);
        assertThat(countSql("SELECT count(*) FROM kb_chunk k JOIN kb_document d ON d.id = k.document_id"
                + " WHERE d.source_type <> 'MEMO'")).isEqualTo(chunkCount);
        assertThat(countSql("SELECT count(*) FROM chat_session")).isEqualTo(sessionCount);
        assertThat(countSql("SELECT count(*) FROM chat_message")).isEqualTo(messageCount);
        assertThat(countSql("SELECT count(*) FROM chat_citation")).isEqualTo(citationCount);
        assertThat(countSql("SELECT count(*) FROM kb_mcp_token")).isEqualTo(tokenCount);
        assertThat(countSql("SELECT count(*) FROM kb_category WHERE id <> '" + PRESET_ID + "'"))
                .isEqualTo(nonPresetCategoryCount);
    }
}
