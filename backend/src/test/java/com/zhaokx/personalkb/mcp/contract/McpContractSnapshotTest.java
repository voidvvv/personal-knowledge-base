package com.zhaokx.personalkb.mcp.contract;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import com.zhaokx.personalkb.chat.application.ChatRetrievalService;
import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RetrievalQuery;
import com.zhaokx.personalkb.document.domain.ChunkRepository.RelevantChunk;
import com.zhaokx.personalkb.document.infrastructure.JdbcChunkRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 16.9 检索一致性契约（Java 侧）：Testcontainers pgvector 容器装同一份夹具文件
 * （mcp/test/fixtures/kb-contract-fixture.json），跑生产 JdbcChunkRepository 的检索 SQL
 * （事务内 SET LOCAL），dedup/rank 走生产 ChatRetrievalService 静态方法，
 * 产出与 TS 侧同构的快照并与 mcp/test/fixtures/contract-snapshot.json 对比。
 */
class McpContractSnapshotTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path FIXTURE_FILE =
            Path.of("../mcp/test/fixtures/kb-contract-fixture.json");
    private static final Path SNAPSHOT_FILE =
            Path.of("../mcp/test/fixtures/contract-snapshot.json");

    private static final org.testcontainers.postgresql.PostgreSQLContainer POSTGRES =
            new org.testcontainers.postgresql.PostgreSQLContainer(
                    org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:pg17"));

    private JdbcChunkRepository repository;
    private TransactionTemplate tx;
    private Map<String, JsonNode> questionsById;

    @BeforeAll
    static void startContainer() {
        POSTGRES.start();
    }

    @AfterAll
    static void stopContainer() {
        POSTGRES.stop();
    }

    @org.junit.jupiter.api.BeforeEach
    void setUp() throws Exception {
        String url = POSTGRES.getJdbcUrl();
        resetDatabase(url);
        applyMigrations(url);
        questionsById = new LinkedHashMap<>();
        JsonNode fixture = JSON.readTree(Files.readString(FIXTURE_FILE));
        for (JsonNode q : fixture.path("questions")) {
            questionsById.put(q.path("id").asString(), q);
        }
        insertFixtureData(url, fixture);
        DataSource ds = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcClient client = JdbcClient.create(ds);
        this.repository = new JdbcChunkRepository(client, new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(ds));
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    }

    /** 每个用例重建库（夹具装好即查），保证用例间无残留。 */
    private static void resetDatabase(String url) throws java.sql.SQLException {
        try (Connection conn = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement st = conn.createStatement()) {
            st.execute("DROP SCHEMA public CASCADE");
            st.execute("CREATE SCHEMA public");
        }
    }

    /** 按 16.9：两侧装同一份迁移（V1–V8；17.2.5：主应用一侧新脚本要手动加进清单）。 */
    private static void applyMigrations(String url) throws Exception {
        try (Connection conn = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement st = conn.createStatement()) {
            for (String script : List.of(
                    "db/migration/V1__init.sql",
                    "db/migration/V2__seed_default_category.sql",
                    "db/migration/V3__web_page_content.sql",
                    "db/migration/V4__kb_category_embedding.sql",
                    "db/migration/V5__chat_session_categories.sql",
                    "db/migration/V6__mcp_tables.sql",
                    "db/migration/V7__kb_memo.sql",
                    "db/migration/V8__chat_citation_source.sql")) {
                st.execute(readClasspathText(script));
            }
        }
    }

    /** 读 classpath 迁移脚本文本。 */
    private static String readClasspathText(String resource) throws IOException {
        try (java.io.InputStream in = McpContractSnapshotTest.class.getResourceAsStream("/" + resource)) {
            if (in == null) {
                throw new IOException("classpath missing resource: " + resource);
            }
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
    /** 夹具数据：与 TS 侧 insertFixtureData 同一套 INSERT（向量走同一字面量算法）。 */
    private void insertFixtureData(String url, JsonNode fixture) throws Exception {
        try (Connection conn = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement st = conn.createStatement()) {
            st.execute("BEGIN");
            for (JsonNode c : fixture.path("categories")) {
                st.execute("INSERT INTO kb_category (id, name, description) VALUES ('" + c.path("id").asString()
                        + "', '" + c.path("name").asString() + "', '" + c.path("description").asString() + "')");
            }
            for (JsonNode c : fixture.path("categories")) {
                st.execute("INSERT INTO kb_category_embedding (category_id, embedding, embedding_model) VALUES ('"
                        + c.path("id").asString() + "', '" + vectorLiteral(c.path("descVec"), fixture.path("vectorDims").asInt())
                        + "', 'contract-fixture')");
            }
            for (JsonNode d : fixture.path("documents")) {
                st.execute("INSERT INTO kb_document (id, category_id, source_type, title, status, file_name,"
                        + " storage_key, content_sha256) VALUES ('" + d.path("id").asString() + "', '"
                        + d.path("categoryId").asString() + "', 'UPLOAD', '" + d.path("title").asString()
                        + "', 'READY', 'fixture.md', 'contract/" + d.path("id").asString() + "', 'fixture')");
            }
            for (JsonNode k : fixture.path("chunks")) {
                st.execute("INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path,"
                        + " content, char_count, embedding, embedding_model) VALUES ('" + k.path("id").asString()
                        + "', '" + k.path("documentId").asString() + "', '" + k.path("categoryId").asString()
                        + "', " + k.path("chunkIndex").asInt()
                        + ", '" + k.path("headingPath").asString() + "', '" + k.path("content").asString()
                        + "', " + k.path("content").asString().length()
                        + ", '" + vectorLiteral(k.path("embedding"), fixture.path("vectorDims").asInt())
                        + "', 'contract-fixture')");
            }
            st.execute("COMMIT");
        }
    }

    /** 稀疏坐标 → 1024 维向量字面量（与 TS 侧 expandToVectorLiteral 同一算法）。 */
    private static String vectorLiteral(JsonNode spec, int dims) {
        StringBuilder literal = new StringBuilder("[");
        double[] vector = new double[dims];
        for (int i = 0; i < spec.path("dims").size(); i++) {
            vector[spec.path("dims").get(i).asInt()] = spec.path("values").get(i).asDouble();
        }
        for (int i = 0; i < dims; i++) {
            if (i > 0) {
                literal.append(',');
            }
            literal.append(vector[i]);
        }
        return literal.append(']').toString();
    }

    /** 16.9 契约主用例：6 场景跑生产检索链路，产出快照与 TS 侧同构快照对比。 */
    @Test
    void snapshotMatchesTsSideAcrossFixtureScenarios() throws Exception {
        JsonNode canonical = JSON.readTree(Files.readString(SNAPSHOT_FILE));
        List<String> produced = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (JsonNode scenario : canonical.path("scenarios")) {
            String scenarioId = scenario.path("id").asString();
            String questionId = "q" + scenarioId.substring(1);
            JsonNode question = questionsById.get(questionId);
            double[] queryVector = vectorArray(question.path("vector"), 1024);
            List<String> categoryIds = new ArrayList<>();
            for (JsonNode id : scenario.path("categoryIds")) {
                categoryIds.add(id.asString());
            }
            List<RelevantChunk> rows = tx.execute(status -> repository.searchRelevant(
                    new RetrievalQuery(toUuids(categoryIds), queryVector,
                            ChatRetrievalService.candidateLimitFor(categoryIds.size(), 10),
                            0.5, 0.5, null, java.time.Instant.now(), null, null, 5)));
            List<RetrievedChunk> ranked = ChatRetrievalService.rank(ChatRetrievalService.dedupByContent(rows));
            produced.add(fingerprint(scenarioId, categoryIds, ranked, rows));
            expected.add(canonicalFingerprint(scenarioId, categoryIds, scenario.path("chunks")));
        }
        org.assertj.core.api.Assertions.assertThat(produced).containsExactlyElementsOf(expected);
    }


    /**
     * 快照指纹（Java 对象侧）：rank/similarity(%.6f)/kbId/kbName/docId/docTitle/heading/content 逐字段拼接。
     * knowledgeBaseId 取自生产检索行的 chunk.categoryId（dedup 后按 chunkId 回查）。
     */
    private String fingerprint(String scenarioId, List<String> categoryIds,
            List<RetrievedChunk> ranked, List<RelevantChunk> rows) {
        Map<java.util.UUID, RelevantChunk> rowsById = new LinkedHashMap<>();
        for (RelevantChunk row : rows) {
            rowsById.put(row.chunk().id(), row);
        }
        StringBuilder text = new StringBuilder();
        text.append(scenarioId).append('|').append(String.join(",", categoryIds));
        for (RetrievedChunk chunk : ranked) {
            RelevantChunk source = rowsById.get(chunk.chunkId());
            text.append('\n').append(chunk.rank())
                    .append('|').append(String.format("%.6f", chunk.similarity()))
                    .append('|').append(source.chunk().categoryId())
                    .append('|').append(chunk.categoryName())
                    .append('|').append(chunk.documentId())
                    .append('|').append(chunk.documentTitle())
                    .append('|').append(chunk.headingPath())
                    .append('|').append(chunk.content());
        }
        return text.toString();
    }

    /** 快照指纹（canonical JSON 侧）：同一格式，从 TS 侧提交的快照节点构建。 */
    private static String canonicalFingerprint(String scenarioId, List<String> categoryIds, JsonNode chunks) {
        StringBuilder text = new StringBuilder();
        text.append(scenarioId).append('|').append(String.join(",", categoryIds));
        for (JsonNode chunk : chunks) {
            text.append('\n').append(chunk.path("rank").asInt())
                    .append('|').append(String.format("%.6f", chunk.path("similarity").asDouble()))
                    .append('|').append(chunk.path("knowledgeBaseId").asString())
                    .append('|').append(chunk.path("knowledgeBaseName").asString())
                    .append('|').append(chunk.path("documentId").asString())
                    .append('|').append(chunk.path("documentTitle").asString())
                    .append('|').append(chunk.path("headingPath").asString())
                    .append('|').append(chunk.path("content").asString());
        }
        return text.toString();
    }

    /** 夹具问题向量（稀疏坐标 → double[]，与 TS 侧 expandToVectorLiteral 同一算法）。 */
    private static double[] vectorArray(JsonNode spec, int dims) {
        double[] vector = new double[dims];
        for (int i = 0; i < spec.path("dims").size(); i++) {
            vector[spec.path("dims").get(i).asInt()] = spec.path("values").get(i).asDouble();
        }
        return vector;
    }

    private static List<java.util.UUID> toUuids(List<String> ids) {
        List<java.util.UUID> result = new ArrayList<>();
        for (String id : ids) {
            result.add(java.util.UUID.fromString(id));
        }
        return result;
    }
}
