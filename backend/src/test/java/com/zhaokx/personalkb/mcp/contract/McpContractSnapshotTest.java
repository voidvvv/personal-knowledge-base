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

    /**
     * s7–s16 的期望键（17.6.7/18.8 期望表，与 TS 侧 EXPECTED_KEYS 同一张表）：
     * documentId + '#' + headingPath；备忘切片 headingPath 为空串。
     */
    private static final Map<String, List<String>> EXPECTED_KEYS = Map.ofEntries(
            Map.entry("s7", List.of(memoDoc(1))),
            Map.entry("s8", List.of(memoDoc(4))),
            Map.entry("s9", List.of(memoDoc(2), memoDoc(4))),
            Map.entry("s10", List.of(memoDoc(6), memoDoc(5))),
            Map.entry("s11", List.of(memoDoc(9), kb1Chunk("并发/线程池"), kb1Chunk("并发/重复"))),
            Map.entry("s12", List.of(memoDoc(9), memoDoc(1))),
            Map.entry("s13", List.of(kb1Chunk("并发/线程池"), kb1Chunk("并发/重复"), memoDoc(9), kb1Chunk("并发/阈值"))),
            Map.entry("s14", List.of(memoDoc(1))),
            Map.entry("s15", List.of(memoDoc(1))),
            Map.entry("s16", List.of(memoDoc(9), memoDoc(1), kb1Chunk("并发/线程池"), kb1Chunk("并发/重复"))),
            // 日期型时间点场景（2026-12-10 最后一批）：有效期至 15 日的 M10 问「15 日」要返回、
            // 问「16 日」不返回；15 日被取代的 M11 问「15 日」要返回，取代它的新备忘 M12
            // 同查询一起返回（17.6.6 写明的后果：两条当天都有效，由提示词按时间取舍；
            // 并列按记录时间新的在前）。
            Map.entry("s17", List.of(memoDoc(10))),
            Map.entry("s18", List.of()),
            Map.entry("s19", List.of(memoDoc(12), memoDoc(11))),
            // 备忘限额边界上的并列（2026-12-10 评审批次，F2）：M5/M6 对 q8 相似度并列，限额 1，
            // 候选带一个有文档的库让限额生效——留下记录时间新的 M6（窗口排序 similarity DESC,
            // recorded_at DESC, id ASC 把它排在 rank 1）。变异实测：窗口排序丢 recorded_at 时本行失败。
            Map.entry("s20", List.of(memoDoc(6))),
            // 业务有效范围（2026-12-10 评审批次）：M13 记录早于查询范围、范围内仍有效 → 返回；
            // 下界/上界半开区间各一条为空；有效区间与范围完全重合时返回。
            Map.entry("s21", List.of(memoDoc(13))),
            Map.entry("s22", List.of()),
            Map.entry("s23", List.of(memoDoc(13))),
            Map.entry("s24", List.of()),
            // 业务有效范围只有一端（复审阻塞项 3）：开放起点要包含已被取代的 M4；
            // 起点恰好等于 M4.supersededAt、终点恰好等于 M3.validFrom 时按半开区间排除。
            Map.entry("s25", List.of(memoDoc(1), memoDoc(2), memoDoc(4))),
            Map.entry("s26", List.of(memoDoc(1), memoDoc(3))),
            Map.entry("s27", List.of(memoDoc(1), memoDoc(2), memoDoc(4))));

    private static String memoDoc(int n) {
        return "44444444-4444-4444-8444-4444444444" + (n < 10 ? "0" + n : String.valueOf(n)) + "#";
    }

    private static String kb1Chunk(String heading) {
        return "11111111-1111-4111-8111-111111111121#" + heading;
    }

    private static final org.testcontainers.postgresql.PostgreSQLContainer POSTGRES =
            new org.testcontainers.postgresql.PostgreSQLContainer(
                    org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:pg17"));

    private JdbcChunkRepository repository;
    private TransactionTemplate tx;
    private Map<String, JsonNode> questionsById;
    private JsonNode fixtureRoot;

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
        this.fixtureRoot = fixture;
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
                    "db/migration/V8__chat_citation_source.sql",
                    "db/migration/V9__memo_lifecycle.sql",
                    "db/migration/V10__memo_fact.sql",
                    "db/migration/V11__chat_message_reply_to.sql",
                    "db/migration/V12__memo_occurred_at.sql",
                    "db/migration/V13__memo_revision_key.sql",
                    "db/migration/V14__chunk_ingest_revision.sql",
                    "db/migration/V15__memo_fact_revision.sql",
                    "db/migration/V16__published_metadata.sql",
                    "db/migration/V17__memo_hard_delete.sql")) {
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
    @SuppressWarnings("checkstyle:MethodLength")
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
                boolean isMemo = d.has("sourceType") && "MEMO".equals(d.path("sourceType").asString());
                st.execute("INSERT INTO kb_document (id, category_id, source_type, title, status, created_at,"
                        + " file_name, storage_key, content_sha256) VALUES ('" + d.path("id").asString() + "', '"
                        + d.path("categoryId").asString() + "', '" + (isMemo ? "MEMO" : "UPLOAD") + "', '"
                        + d.path("title").asString() + "', 'READY', '" + d.path("recordedAt").asString() + "', "
                        + (isMemo ? "NULL" : "'" + d.path("id").asString() + ".md'") + ", "
                        + (isMemo ? "NULL" : "'contract/" + d.path("id").asString() + "'") + ", "
                        + (isMemo ? "NULL" : "'contract-fixture'") + ")");
            }
            for (JsonNode m : fixture.path("memos")) {
                // 按夹具数组顺序插入：M1 在 M4 之前，满足 kb_memo 自引用外键（M4.superseded_by → M1）。
                st.execute("INSERT INTO kb_memo (document_id, content, valid_from, valid_until, superseded_by, superseded_at)"
                        + " VALUES ('" + m.path("documentId").asString() + "', '" + m.path("content").asString()
                        + "', " + sqlLiteral(m, "validFrom") + ", " + sqlLiteral(m, "validUntil") + ", "
                        + sqlLiteral(m, "supersededBy") + ", " + sqlLiteral(m, "supersededAt") + ")");
            }
            // docs/05 §2.9：夹具文档都是 READY，已发布元数据快照与当前值一致。
            st.execute("""
                    UPDATE kb_document d
                    SET published_title = d.title, published_version = d.version,
                        published_memo_kind = m.kind,
                        published_memo_valid_from = m.valid_from,
                        published_memo_valid_until = m.valid_until,
                        published_memo_occurred_at = m.occurred_at
                    FROM kb_memo m WHERE m.document_id = d.id
                    """);
            st.execute("""
                    UPDATE kb_document SET published_title = title, published_version = version
                    WHERE published_version IS NULL
                    """);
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

    /** 夹具可空字段 → SQL 字面量：NULL 或 '原文'（夹具内容不含单引号）。 */
    private static String sqlLiteral(JsonNode m, String field) {
        String raw = nullableFixtureString(m, field);
        return raw == null ? "NULL" : "'" + raw + "'";
    }

    /** 夹具可空字段读数：缺失或 JSON null → null（NullNode.asString 不回退默认值）。 */
    private static String nullableFixtureString(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value == null || value.isNull() || value.isMissingNode() ? null : value.asString();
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

    /** 日期型时间点的「只给日期」写法：两侧同一条解析规则（与 TS 侧 parseScenarioAsOf 逐字对应）。 */
    private static final java.util.regex.Pattern DATE_ONLY =
            java.util.regex.Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    /** 17.6.7 场景五参数 + 顶层 defaultAsOf 装进检索入参并执行（s7–s19 与 s1–s6 同一条链路）。 */
    private List<RelevantChunk> searchScenario(JsonNode scenario, List<String> categoryIds, double[] queryVector) {
        double memoMinSimilarity = scenario.has("memoMinSimilarity")
                ? scenario.path("memoMinSimilarity").asDouble() : 0.5;
        Integer memoMax = scenario.has("memoMaxInContext") && scenario.path("memoMaxInContext").asInt() > 0
                ? Integer.valueOf(scenario.path("memoMaxInContext").asInt()) : null;
        String asOfRaw = scenario.has("asOf")
                ? scenario.path("asOf").asString() : fixtureRoot.path("defaultAsOf").asString();
        // 日期型时间点（只写 YYYY-MM-DD）按北京时间换算：asOf=那天 23:59:59（起算型比较用）、
        // asOfDayStart=那天 00:00:00（终止型比较用）；带时刻或缺省时两者同值（行为不变）。
        java.time.Instant asOf;
        java.time.Instant asOfDayStart;
        if (DATE_ONLY.matcher(asOfRaw).matches()) {
            java.time.LocalDate day = java.time.LocalDate.parse(asOfRaw);
            java.time.ZoneId beijing = java.time.ZoneId.of("Asia/Shanghai");
            asOf = day.atTime(23, 59, 59).atZone(beijing).toInstant();
            asOfDayStart = day.atStartOfDay(beijing).toInstant();
        } else {
            asOf = java.time.Instant.parse(asOfRaw);
            asOfDayStart = asOf;
        }
        java.time.Instant rangeFrom = scenario.has("rangeFrom")
                ? java.time.Instant.parse(scenario.path("rangeFrom").asString()) : null;
        java.time.Instant rangeUntil = scenario.has("rangeUntil")
                ? java.time.Instant.parse(scenario.path("rangeUntil").asString()) : null;
        // docs/05 §2.5（评审批次）：业务有效范围只参与区间求交，不隐式过滤记录时间。
        java.time.Instant validRangeFrom = scenario.has("validRangeFrom")
                ? java.time.Instant.parse(scenario.path("validRangeFrom").asString()) : null;
        java.time.Instant validRangeUntil = scenario.has("validRangeUntil")
                ? java.time.Instant.parse(scenario.path("validRangeUntil").asString()) : null;
        boolean historyMode = validRangeFrom != null || validRangeUntil != null;
        return tx.execute(status -> repository.searchRelevant(
                new RetrievalQuery(toUuids(categoryIds), queryVector,
                        ChatRetrievalService.candidateLimitFor(categoryIds.size(), 10),
                        0.5, memoMinSimilarity, memoMax, asOf, asOfDayStart, rangeFrom, rangeUntil, 5,
                        validRangeFrom, validRangeUntil, historyMode)));
    }

    /** 16.9 契约主用例：16 场景，s1–s6 原样、s7–s16 带来源类型与记录时间，与 TS 侧快照逐条对比。 */
    @Test
    void snapshotMatchesTsSideAcrossFixtureScenarios() throws Exception {
        JsonNode canonical = JSON.readTree(Files.readString(SNAPSHOT_FILE));
        Map<String, JsonNode> canonicalById = new LinkedHashMap<>();
        for (JsonNode s : canonical.path("scenarios")) {
            canonicalById.put(s.path("id").asString(), s);
        }
        List<String> produced = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (JsonNode scenario : fixtureRoot.path("scenarios")) {
            String scenarioId = scenario.path("id").asString();
            JsonNode question = questionsById.get(scenario.path("questionId").asString());
            double[] queryVector = vectorArray(question.path("vector"), 1024);
            List<String> categoryIds = new ArrayList<>();
            for (JsonNode id : scenario.path("categoryIds")) {
                categoryIds.add(id.asString());
            }
            // 17.6.7 场景五参数 + 顶层 defaultAsOf（项目经理 2026-12-10 确认：无时间点场景读夹具，不取当前时间）
            List<RelevantChunk> rows = searchScenario(scenario, categoryIds, queryVector);
            // docs/05 §3/§8：去重放在最终 topK 之前；备忘配额在去重之后消耗（两侧同一顺序）
            Integer memoMax = scenario.has("memoMaxInContext") && scenario.path("memoMaxInContext").asInt() > 0
                    ? Integer.valueOf(scenario.path("memoMaxInContext").asInt()) : null;
            boolean hasDocuments = !rows.isEmpty() && rows.getFirst().hasDocuments();
            List<RetrievedChunk> ranked = ChatRetrievalService.rank(
                    ChatRetrievalService.dedupForTopK(rows, Map.of(), 5, memoMax, hasDocuments));
            // 两侧各自的单元断言（17.6.7/18.8 期望表）：s7–s16 返回哪些条、什么顺序
            if (EXPECTED_KEYS.containsKey(scenarioId)) {
                List<String> keys = new ArrayList<>();
                Map<java.util.UUID, RelevantChunk> rowsById = new LinkedHashMap<>();
                for (RelevantChunk row : rows) {
                    rowsById.put(row.chunk().id(), row);
                }
                for (RetrievedChunk chunk : ranked) {
                    RelevantChunk source = rowsById.get(chunk.chunkId());
                    keys.add(source.chunk().documentId() + "#" + java.util.Objects.requireNonNullElse(
                            source.chunk().headingPath(), ""));
                }
                org.assertj.core.api.Assertions.assertThat(keys).containsExactlyElementsOf(EXPECTED_KEYS.get(scenarioId));
            }
            boolean withSource = EXPECTED_KEYS.containsKey(scenarioId);
            produced.add(fingerprint(scenarioId, categoryIds, ranked, rows, withSource));
            expected.add(canonicalFingerprint(scenarioId, categoryIds,
                    canonicalById.get(scenarioId).path("chunks"), withSource));
        }
        org.assertj.core.api.Assertions.assertThat(produced).containsExactlyElementsOf(expected);
    }


    /**
     * 快照指纹（Java 对象侧）：rank/similarity(%.6f)/kbId/kbName/docId/docTitle/heading/content 逐字段拼接。
     * knowledgeBaseId 取自生产检索行的 chunk.categoryId（dedup 后按 chunkId 回查）。
     */
    private String fingerprint(String scenarioId, List<String> categoryIds,
            List<RetrievedChunk> ranked, List<RelevantChunk> rows, boolean withSource) {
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
            if (withSource) {
                text.append('|').append(source.sourceType())
                        .append('|').append(formatRecordedAt(source.recordedAt()));
            }
        }
        return text.toString();
    }

    /** 记录时间快照口径：恒带毫秒三位的 UTC ISO 字符串（与 TS 侧 toISOString 一致；18.8 s16）。 */
    private static String formatRecordedAt(java.time.Instant instant) {
        if (instant == null) {
            return "null";
        }
        return java.time.format.DateTimeFormatter
                .ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.ROOT)
                .withZone(java.time.ZoneOffset.UTC)
                .format(instant);
    }

    /** 快照指纹（canonical JSON 侧）：同一格式，从 TS 侧提交的快照节点构建。 */
    private static String canonicalFingerprint(String scenarioId, List<String> categoryIds, JsonNode chunks,
            boolean withSource) {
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
            if (withSource) {
                text.append('|').append(chunk.path("sourceType").asString())
                        .append('|').append(chunk.path("recordedAt").asString());
            }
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
