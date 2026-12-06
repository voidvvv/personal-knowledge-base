package com.zhaokx.personalkb.system;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V5 迁移安全（16.11）：先建出 v1 的会话数据（V1-V3 + 单值 category_id 的会话），
 * 执行 V5 后断言绑定搬进关联表、会话/消息/引用全部保留。
 * 测试自带恢复逻辑（重放全部迁移并写回 flyway history），
 * 不影响共用同一 Testcontainers 库的其他用例。
 */
public class ChatSessionCategoryMigrationSafetyTest extends AbstractIntegrationTest {

    private static final String CAT_ID = "10000000-0000-0000-0000-000000000001";
    private static final String SESSION_ID = "20000000-0000-0000-0000-000000000002";
    private static final String MESSAGE_ID = "30000000-0000-0000-0000-000000000003";
    private static final String CHUNK_ID = "40000000-0000-0000-0000-000000000004";
    private static final String DOC_ID = "50000000-0000-0000-0000-000000000005";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void rebuildSchemaToV1() {
        resetSchema();
        flyway("3").migrate();
    }

    @AfterEach
    void restoreLatestSchema() {
        resetSchema();
        flyway(null).migrate();
    }

    @Test
    void v5_migratesLegacySessions_withoutDataLoss() {
        seedLegacyV1Data();
        flyway(null).migrate();

        assertThat(bindingCount(SESSION_ID, CAT_ID)).isEqualTo(1);
        assertThat(sessionCount()).isEqualTo(1);
        assertThat(messageCount()).isEqualTo(1);
        assertThat(citationCount()).isEqualTo(1);
        assertThat(citationCategoryName()).isNull();
        assertThat(columnExists("chat_session", "category_id")).isFalse();
        assertThat(columnExists("chat_citation", "category_name")).isTrue();
        assertThat(indexExists("idx_session_category_updated")).isFalse();
        assertThat(indexExists("idx_ssc_category")).isTrue();
    }

    private void seedLegacyV1Data() {
        jdbcTemplate.update("""
                INSERT INTO kb_category (id, name, description, version)
                VALUES (?::uuid, ?, NULL, 0)
                """, CAT_ID, "M2遗留知识库");
        jdbcTemplate.update("""
                INSERT INTO chat_session (id, category_id, title)
                VALUES (?::uuid, ?::uuid, 'M2迁移安全用会话')
                """, SESSION_ID, CAT_ID);
        jdbcTemplate.update("""
                INSERT INTO chat_message (id, session_id, role, content, status)
                VALUES (?::uuid, ?::uuid, 'USER', '迁移前的用户消息', 'COMPLETE')
                """, MESSAGE_ID, SESSION_ID);
        jdbcTemplate.update("""
                INSERT INTO chat_citation (message_id, rank, chunk_id, document_id, document_title,
                    chunk_index, content, similarity)
                VALUES (?::uuid, 1, ?::uuid, ?::uuid, '迁移前文档', 0, '迁移前切片内容', 0.9)
                """, MESSAGE_ID, CHUNK_ID, DOC_ID);
    }

    private Flyway flyway(String targetVersion) {
        FluentConfiguration configuration = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration");
        if (targetVersion == null) {
            configuration.target(MigrationVersion.LATEST);
        } else {
            configuration.target(MigrationVersion.fromVersion(targetVersion));
        }
        return configuration.load();
    }

    private void resetSchema() {
        jdbcTemplate.execute("DROP SCHEMA public CASCADE");
        jdbcTemplate.execute("CREATE SCHEMA public");
        jdbcTemplate.execute("CREATE EXTENSION IF NOT EXISTS vector");
    }

    private int bindingCount(String sessionId, String categoryId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM chat_session_category
                WHERE session_id = ?::uuid AND category_id = ?::uuid
                """, Integer.class, sessionId, categoryId);
        return count == null ? 0 : count;
    }

    private int sessionCount() {
        return countOf("chat_session");
    }

    private int messageCount() {
        return countOf("chat_message");
    }

    private int citationCount() {
        return countOf("chat_citation");
    }

    private int countOf(String table) {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Integer.class);
        return count == null ? 0 : count;
    }

    private String citationCategoryName() {
        return jdbcTemplate.queryForObject(
                "SELECT category_name FROM chat_citation LIMIT 1", String.class);
    }

    private boolean columnExists(String table, String column) {
        Integer found = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = ? AND column_name = ?
                """, Integer.class, table, column);
        return found != null && found > 0;
    }

    private boolean indexExists(String indexName) {
        Integer found = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM pg_indexes WHERE indexname = ?", Integer.class, indexName);
        return found != null && found > 0;
    }
}
