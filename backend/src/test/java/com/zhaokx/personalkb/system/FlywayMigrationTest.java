package com.zhaokx.personalkb.system;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 13.2 验收第 2 条：pgvector/pgvector:pg17 容器里迁移成功、HNSW 索引存在、
 * 第二个上下文重复迁移不出错（见 AbstractIntegrationTest 的多上下文复用）。
 */
class FlywayMigrationTest extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void migrationCreatesTables_andHnswIndexExists() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
        assertThat(tables).contains("kb_category", "kb_document", "kb_document_text",
                "kb_chunk", "chat_session", "chat_message", "chat_citation");
        String hnsw = jdbcTemplate.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE tablename = 'kb_chunk' AND indexdef LIKE '%hnsw%'",
                String.class);
        assertThat(hnsw).contains("vector_cosine_ops");
    }

    @Test
    void vectorExtensionInstalled() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM pg_extension WHERE extname = 'vector'", Integer.class);
        assertThat(count).isEqualTo(1);
    }

    /** 17.2.5：V7 建备忘表与索引、文档表加入库代号、换来源类型约束、预置"备忘"知识库。 */
    @Test
    void memoMigration_appliesV7V8_andSeedsPresetCategory() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
        assertThat(tables).contains("kb_memo");
        List<String> documentColumns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'kb_document'",
                String.class);
        assertThat(documentColumns).contains("ingest_revision");
        List<String> citationColumns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'chat_citation'",
                String.class);
        assertThat(citationColumns).contains("source_type", "recorded_at");
        String sourceTypeCheck = jdbcTemplate.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ck_document_source_type'",
                String.class);
        assertThat(sourceTypeCheck).contains("UPLOAD").contains("WEB").contains("MEMO");
        Integer presetCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM kb_category WHERE id = '9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e'"
                        + " AND name = '备忘'",
                Integer.class);
        assertThat(presetCount).isEqualTo(1);
        List<String> memoIndexes = jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename = 'kb_memo'", String.class);
        assertThat(memoIndexes).contains("idx_memo_superseded_by", "idx_memo_valid_until");
    }

    /** docs/05 §3：V9 归档/修订、V10 事实版本与排他约束、V11 聊天轮次显式关联。 */
    @Test
    void lifecycleFactReplyMigration_appliesV9V10V11() {
        List<String> memoColumns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'kb_memo'", String.class);
        assertThat(memoColumns).contains("archived_at", "purged_at", "occurred_at");
        List<String> documentColumns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'kb_document'",
                String.class);
        assertThat(documentColumns).contains("published_ingest_revision");
        List<String> messageColumns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'chat_message'",
                String.class);
        assertThat(messageColumns).contains("reply_to_message_id");
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
        assertThat(tables).contains("kb_memo_revision", "kb_memo_fact");
        String exclusion = jdbcTemplate.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ex_memo_fact_single_value'",
                String.class);
        assertThat(exclusion).contains("EXCLUDE").contains("CONFIRMED");
    }
}
