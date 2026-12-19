package com.zhaokx.personalkb.system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.PersonalKbApplication;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 托管数据库（Neon 等）场景的 Flyway 认领行为：
 * 库里已按 V1~V3 手工建好表、但没有 flyway_schema_history 时的两种结局。
 * 不走 @SpringBootTest：手工预建库后用 SpringApplicationBuilder 按环境变量驱动的
 * 两个占位符逐个启动真实应用上下文，断言数据库侧的结果。
 */
class FlywayBaselineMigrationTest {

    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg17"));

    @Test
    void nonEmptyBaselinePreservesFailedAndNonFirstGeneration() throws Exception {
        String url = createEmptyDatabase("revision_backfill");
        var config = org.flywaydb.core.Flyway.configure().dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        config.target("21").load().migrate();
        try (Connection conn = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement st = conn.createStatement()) {
            st.execute("""
                    INSERT INTO kb_document(id,category_id,source_type,status,title,file_name,storage_key,content_sha256,
                            ingest_revision,published_ingest_revision)
                    SELECT gen_random_uuid(), (SELECT id FROM kb_category LIMIT 1), 'UPLOAD', state, state, 'a.txt',
                            'fixture-' || state, repeat('a',64), 7, 7
                    FROM (VALUES ('READY'), ('FAILED'), ('PROCESSING')) fixture(state)
                    """);
            var flyway = org.flywaydb.core.Flyway.configure().dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                    .load();
            flyway.migrate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            try (var rows = st.executeQuery("""
                    SELECT count(*) FROM kb_document d JOIN kb_file_revision r ON r.document_id = d.id
                    WHERE d.current_revision = 1 AND r.revision = 1 AND r.storage_key = d.storage_key
                    AND r.ingest_revision = 7 AND d.status = r.initial_status AND d.published_ingest_revision = 7
                    """)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isEqualTo(3);
            }
        }
    }

    @BeforeAll
    static void startContainer() {
        POSTGRES.start();
    }

    @AfterAll
    static void stopContainer() {
        POSTGRES.stop();
    }

    /** 新建一个干净的空库（先强删旧的同名库），返回它的 JDBC URL。 */
    private static String createEmptyDatabase(String dbName) throws SQLException {
        String host = POSTGRES.getHost();
        String port = POSTGRES.getMappedPort(5432).toString();
        String adminUrl = "jdbc:postgresql://" + host + ":" + port + "/postgres";
        String url = "jdbc:postgresql://" + host + ":" + port + "/" + dbName;
        try (Connection conn = DriverManager.getConnection(adminUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement st = conn.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
            st.execute("CREATE DATABASE " + dbName);
        }
        return url;
    }

    /** 模拟手工执行建表脚本：V1~V3 全部跑完但不产生 flyway_schema_history。 */
    private static void applyMigrationsManually(String url) throws SQLException, IOException {
        List<String> scripts = List.of(
                "db/migration/V1__init.sql",
                "db/migration/V2__seed_default_category.sql",
                "db/migration/V3__web_page_content.sql");
        try (Connection conn = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement st = conn.createStatement()) {
            for (String script : scripts) {
                st.execute(readClasspathText(script));
            }
        }
    }

    /** 读 classpath 下的文本资源。 */
    private static String readClasspathText(String resource) throws IOException {
        try (InputStream in = FlywayBaselineMigrationTest.class.getResourceAsStream("/" + resource)) {
            if (in == null) {
                throw new IOException("classpath missing resource: " + resource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** 用 mock profile 启动真实应用上下文（随机端口）；flywayArgs 用环境变量名作命令行参数传入。 */
    private static ConfigurableApplicationContext startApp(String url, String... flywayArgs) {
        List<String> args = new ArrayList<>(List.of(flywayArgs));
        args.addAll(List.of(
                "--server.port=" + System.getProperty("test.migration.port", "0"),
                "--spring.profiles.active=mock",
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--app.storage.local-dir=target/test-uploads",
                "--app.ingest.inspection-interval-ms=3600000"));
        return new SpringApplicationBuilder(PersonalKbApplication.class).run(args.toArray(new String[0]));
    }

    /** 读 flyway_schema_history 的全部 (version, type, success) 行。 */
    private static List<String[]> readHistory(String url) throws SQLException {
        List<String[]> rows = new ArrayList<>();
        String sql = "SELECT version, type, success FROM flyway_schema_history ORDER BY installed_rank";
        try (Connection conn = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                rows.add(new String[] {rs.getString(1), rs.getString(2), rs.getString(3)});
            }
        }
        return rows;
    }

    /** 数一张表的行数。 */
    private static int countRows(String url, String table) throws SQLException {
        try (Connection conn = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery("SELECT count(*) FROM " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    /** 库里已手工建好 V1~V3 的表、开了 baseline-on-migrate：启动成功，只记一条 v3 基线、不重放迁移。 */
    @Test
    @SuppressWarnings("checkstyle:MethodLength")
    void baselineOnMigrate_claimsPrebuiltSchemaWithoutRerunningMigrations() throws Exception {
        String url = createEmptyDatabase("kb_baseline_ok");
        applyMigrationsManually(url);
        ConfigurableApplicationContext ctx =
                startApp(url, "--FLYWAY_BASELINE_ON_MIGRATE=true", "--FLYWAY_BASELINE_VERSION=3");
        try {
            List<String[]> history = readHistory(url);
            assertThat(history).hasSize(23);
            assertThat(history.get(1)[0]).isEqualTo("4");
            assertThat(history.get(1)[1]).isEqualTo("SQL");
            assertThat(history.get(2)[0]).isEqualTo("5");
            assertThat(history.get(2)[1]).isEqualTo("SQL");
            assertThat(history.get(3)[0]).isEqualTo("6");
            assertThat(history.get(3)[1]).isEqualTo("SQL");
            assertThat(history.get(4)[0]).isEqualTo("7");
            assertThat(history.get(4)[1]).isEqualTo("SQL");
            assertThat(history.get(5)[0]).isEqualTo("8");
            assertThat(history.get(5)[1]).isEqualTo("SQL");
            assertThat(history.get(6)[0]).isEqualTo("9");
            assertThat(history.get(6)[1]).isEqualTo("SQL");
            assertThat(history.get(7)[0]).isEqualTo("10");
            assertThat(history.get(7)[1]).isEqualTo("SQL");
            assertThat(history.get(8)[0]).isEqualTo("11");
            assertThat(history.get(8)[1]).isEqualTo("SQL");
            assertThat(history.get(9)[0]).isEqualTo("12");
            assertThat(history.get(9)[1]).isEqualTo("SQL");
            assertThat(history.get(10)[0]).isEqualTo("13");
            assertThat(history.get(10)[1]).isEqualTo("SQL");
            assertThat(history.get(11)[0]).isEqualTo("14");
            assertThat(history.get(11)[1]).isEqualTo("SQL");
            assertThat(history.get(12)[0]).isEqualTo("15");
            assertThat(history.get(12)[1]).isEqualTo("SQL");
            assertThat(history.get(13)).containsExactly("16", "SQL", "t");
            assertThat(history.get(14)).containsExactly("17", "SQL", "t");
            assertThat(history.get(15)).containsExactly("18", "SQL", "t");
            assertThat(history.get(16)).containsExactly("19", "SQL", "t");
            assertThat(history.get(17)).containsExactly("20", "SQL", "t");
            assertThat(history.get(18)).containsExactly("21", "SQL", "t");
            assertThat(history.get(19)).containsExactly("22", "SQL", "t");
            assertThat(history.get(20)).containsExactly("23", "SQL", "t");
            assertThat(history.get(21)).containsExactly("24", "SQL", "t");
            assertThat(history.get(22)).containsExactly("25", "SQL", "t");
            assertThat(history.get(0)).containsExactly("3", "BASELINE", "t");
            // 基线之后只追加比基线新的迁移（v2 起含 V5/V6，v3 起含 V7/V8），绝不重放 V1-V3
            // （kb_category 只有 V2、V7 两个种子的 2 行，V2 的种子没有被重放成 3 行）
            for (int i = 1; i < history.size(); i++) {
                assertThat(Integer.parseInt(history.get(i)[0])).isGreaterThan(3);
            }
            assertThat(countRows(url, "kb_category")).isEqualTo(2);
            assertThat(countRows(url, "kb_web_page_content")).isZero();
            assertThat(countRows(url, "chat_session_category")).isZero();
            assertThat(countRows(url, "kb_mcp_token")).isZero();
            assertThat(countRows(url, "kb_mcp_call_log")).isZero();
        } finally {
            ctx.close();
        }
    }

    /** 同样的预建库、不开 baseline：启动失败，报的正是托管库场景下那条 no schema history table 错。 */
    @Test
    void withoutBaselineFlags_startupFailsWithSchemaHistoryError() throws Exception {
        String url = createEmptyDatabase("kb_baseline_fail");
        applyMigrationsManually(url);
        assertThatThrownBy(() -> startApp(url))
                .hasStackTraceContaining("Found non-empty schema")
                .hasStackTraceContaining("no schema history table");
    }

    /** 删掉 public schema（Neon 实际事故场景：DROP SCHEMA public CASCADE）。 */
    private static void dropPublicSchema(String url) throws SQLException {
        try (Connection conn = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement st = conn.createStatement()) {
            st.execute("DROP SCHEMA public CASCADE");
        }
    }

    /** 连 public 都被删掉（vector 扩展随之消失）：应用应自建 public 并把全部迁移跑完。 */
    @Test
    void publicDropped_appRecreatesSchemaAndMigrationsSucceed() throws Exception {
        String url = createEmptyDatabase("kb_public_dropped");
        dropPublicSchema(url);
        ConfigurableApplicationContext ctx = startApp(url);
        try {
            List<String[]> history = readHistory(url);
            assertThat(history).hasSize(26);
            assertThat(history.get(0)[1]).isEqualTo("SCHEMA");
            assertThat(history.get(1)[0]).isEqualTo("1");
            assertThat(history.get(2)[0]).isEqualTo("2");
            assertThat(history.get(3)[0]).isEqualTo("3");
            assertThat(history.get(4)[0]).isEqualTo("4");
            assertThat(history.get(5)[0]).isEqualTo("5");
            assertThat(history.get(6)[0]).isEqualTo("6");
            assertThat(history.get(7)[0]).isEqualTo("7");
            assertThat(history.get(8)[0]).isEqualTo("8");
            assertThat(history.get(9)[0]).isEqualTo("9");
            assertThat(history.get(10)[0]).isEqualTo("10");
            assertThat(history.get(11)[0]).isEqualTo("11");
            assertThat(history.get(12)[0]).isEqualTo("12");
            assertThat(history.get(13)[0]).isEqualTo("13");
            assertThat(history.get(14)[0]).isEqualTo("14");
            assertThat(history.get(15)[0]).isEqualTo("15");
            assertThat(history.get(16)[0]).isEqualTo("16");
            assertThat(history.get(17)).containsExactly("17", "SQL", "t");
            assertThat(history.get(18)).containsExactly("18", "SQL", "t");
            assertThat(history.get(19)).containsExactly("19", "SQL", "t");
            assertThat(history.get(20)).containsExactly("20", "SQL", "t");
            assertThat(history.get(21)).containsExactly("21", "SQL", "t");
            assertThat(history.get(22)).containsExactly("22", "SQL", "t");
            assertThat(history.get(23)).containsExactly("23", "SQL", "t");
            assertThat(history.get(24)).containsExactly("24", "SQL", "t");
            assertThat(history.get(25)).containsExactly("25", "SQL", "t");
            assertThat(countRows(url, "public.kb_mcp_token")).isZero();
            assertThat(countRows(url, "public.kb_mcp_call_log")).isZero();
            assertThat(countRows(url, "public.kb_category")).isEqualTo(2);
            String extSchema = queryScalar(url,
                    "SELECT n.nspname FROM pg_extension e JOIN pg_namespace n ON e.extnamespace = n.oid"
                            + " WHERE e.extname = 'vector'");
            assertThat(extSchema).isEqualTo("public");
        } finally {
            ctx.close();
        }
    }

    /** 执行返回单值的查询。 */
    private static String queryScalar(String url, String sql) throws SQLException {
        try (Connection conn = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

}

