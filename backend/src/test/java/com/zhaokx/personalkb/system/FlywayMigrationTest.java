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
}
