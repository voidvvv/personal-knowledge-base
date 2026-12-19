package com.zhaokx.personalkb.wiki;

import static com.zhaokx.personalkb.wiki.WikiRows.EVIDENCE;
import static com.zhaokx.personalkb.wiki.WikiRows.JSON;
import static com.zhaokx.personalkb.wiki.WikiRows.PAGE;
import static com.zhaokx.personalkb.wiki.WikiRows.SOURCE;
import static com.zhaokx.personalkb.wiki.WikiRows.SUMMARY;
import static com.zhaokx.personalkb.wiki.WikiRows.first;
import static com.zhaokx.personalkb.wiki.WikiRows.instant;
import static com.zhaokx.personalkb.wiki.WikiRows.uuid;
import static com.zhaokx.personalkb.wiki.WikiRows.uuidArray;

import com.pgvector.PGvector;
import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.document.domain.SourceType;
import com.zhaokx.personalkb.common.util.SqlLikeEscaper;
import com.zhaokx.personalkb.wiki.WikiTypes.Block;
import com.zhaokx.personalkb.wiki.WikiTypes.Change;
import com.zhaokx.personalkb.wiki.WikiTypes.CompilerPage;
import com.zhaokx.personalkb.wiki.WikiTypes.Draft;
import com.zhaokx.personalkb.wiki.WikiTypes.Issue;
import com.zhaokx.personalkb.wiki.WikiTypes.LintRun;
import com.zhaokx.personalkb.wiki.WikiTypes.Evidence;
import com.zhaokx.personalkb.wiki.WikiTypes.Link;
import com.zhaokx.personalkb.wiki.WikiTypes.Page;
import com.zhaokx.personalkb.wiki.WikiTypes.PageType;
import com.zhaokx.personalkb.wiki.WikiTypes.Policy;
import com.zhaokx.personalkb.wiki.WikiTypes.Review;
import com.zhaokx.personalkb.wiki.WikiTypes.SearchHit;
import com.zhaokx.personalkb.wiki.WikiTypes.Source;
import com.zhaokx.personalkb.wiki.WikiTypes.Summary;
import com.zhaokx.personalkb.wiki.WikiTypes.Version;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
class WikiStore {

    private static final String SOURCE_COLUMNS = """
            SELECT c.id, c.document_id, c.ingest_revision, c.chunk_index, c.heading_path,
                coalesce(d.published_title, d.title) AS document_title, c.content
            FROM kb_chunk c JOIN kb_document d ON d.id = c.document_id AND d.alias_of IS NULL AND d.source_type <> 'MEMO'
              AND c.ingest_revision = d.published_ingest_revision AND d.status = 'READY'
            """;
    private static final RowMapper<Policy> POLICY = (rs, n) -> new Policy(uuid(rs, "category_id"),
            rs.getBoolean("enabled"), rs.getBoolean("auto_compile"), rs.getBoolean("auto_publish"));

    private final JdbcTemplate jdbc;

    WikiStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Policy> policies() {
        return jdbc.query("""
                SELECT c.id AS category_id, coalesce(p.enabled, false) AS enabled,
                    coalesce(p.auto_compile, false) AS auto_compile, coalesce(p.auto_publish, false) AS auto_publish
                FROM kb_category c LEFT JOIN wiki_policy p ON p.category_id = c.id
                WHERE c.id <> '9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e'
                ORDER BY c.name
                """, POLICY);
    }

    Policy policy(UUID categoryId, boolean lock) {
        return first(jdbc.query("SELECT * FROM wiki_policy WHERE category_id = ?"
                + (lock ? " FOR NO KEY UPDATE" : ""), POLICY, categoryId));
    }

    Policy updatePolicy(Policy policy) {
        return first(jdbc.query("""
                INSERT INTO wiki_policy (category_id, enabled, auto_compile, auto_publish)
                SELECT id, ?, ?, ? FROM kb_category WHERE id = ?
                    AND id <> '9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e'
                ON CONFLICT (category_id) DO UPDATE SET enabled = excluded.enabled, auto_compile = excluded.auto_compile,
                    auto_publish = excluded.auto_publish, updated_at = now()
                RETURNING *
                """, POLICY, policy.enabled(), policy.autoCompile(), policy.autoPublish(), policy.categoryId()));
    }

    List<Summary> index(UUID categoryId) {
        return jdbc.query("""
                SELECT * FROM wiki_visible_page WHERE category_id = ?
                ORDER BY (page_type = 'INDEX') DESC, title, id LIMIT 250
                """, SUMMARY, categoryId);
    }

    List<CompilerPage> compilerContext(UUID category, String topic) {
        return jdbc.query("""
                SELECT p.*, left(p.markdown, 1400) AS excerpt, v.conflicts
                FROM wiki_visible_page p JOIN wiki_version v ON (v.page_id, v.version) = (p.id, p.version)
                WHERE p.category_id = ?
                ORDER BY (p.slug = ? OR p.title ILIKE ?) DESC, p.updated_at DESC, p.id
                LIMIT 18
                """, (rs, n) -> new CompilerPage(rs.getString("slug"), PageType.valueOf(rs.getString("page_type")),
                rs.getString("title"), List.of((String[]) rs.getArray("aliases").getArray()), rs.getString("excerpt"),
                List.of((String[]) rs.getArray("conflicts").getArray())),
                category, WikiValidation.slugFor(topic), "%" + SqlLikeEscaper.escape(topic) + "%");
    }

    List<SearchHit> search(List<UUID> categories, String term, int limit, PGvector vector, String model) {
        if (categories.isEmpty()) {
            return List.of();
        }
        String pattern = "%" + SqlLikeEscaper.escape(term) + "%";
        List<Summary> results = jdbc.query("""
                WITH candidates AS (
                    SELECT p.*, CASE WHEN lower(p.slug) = lower(?) OR lower(p.title) = lower(?)
                            OR EXISTS (SELECT 1 FROM unnest(p.aliases) a WHERE lower(a) = lower(?)) THEN 4
                        WHEN p.title ILIKE ? OR EXISTS (SELECT 1 FROM unnest(p.aliases) a WHERE a ILIKE ?) THEN 2
                        WHEN EXISTS (SELECT 1 FROM jsonb_array_elements_text(?::jsonb) AS t(term)
                            WHERE strpos(lower(p.markdown), t.term) > 0
                            OR EXISTS (SELECT 1 FROM wiki_visible_evidence e
                                WHERE e.page_id = p.id AND strpos(lower(e.quote), t.term) > 0)) THEN 1
                        ELSE 0 END AS lexical,
                        CASE WHEN p.embedding_model = ? THEN 1 - (p.embedding <=> ?::vector) ELSE NULL END AS semantic
                    FROM wiki_visible_page p WHERE p.category_id = ANY(?::uuid[])
                )
                SELECT * FROM candidates WHERE lexical > 0 OR semantic >= 0.62
                ORDER BY lexical DESC, semantic DESC NULLS LAST, updated_at DESC, id LIMIT ?
                """, SUMMARY, term, term, term, pattern, pattern, JSON.writeValueAsString(WikiValidation.terms(term)),
                model, vector, uuidArray(categories), limit);
        return results.stream().map(page -> new SearchHit(page, excerpt(page.id(), page.version()),
                evidence(page.id(), page.version(), true))).toList();
    }

    private String excerpt(UUID id, int version) {
        return jdbc.queryForObject("SELECT left(markdown, 420) FROM wiki_visible_page WHERE id = ? AND version = ?",
                String.class, id, version);
    }

    boolean requiresRepair(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM wiki_version WHERE page_id = ? AND state = 'STALE')
                """, Boolean.class, id));
    }

    Page page(UUID id, boolean lock) {
        return first(jdbc.query("SELECT * FROM wiki_page WHERE id = ?" + (lock ? " FOR UPDATE" : ""), PAGE, id));
    }

    Page findPage(UUID category, String slug) {
        return first(jdbc.query("""
                SELECT p.* FROM wiki_page p LEFT JOIN wiki_visible_page v ON v.id = p.id
                WHERE p.category_id = ? AND (p.slug = ? OR ? = ANY(v.aliases))
                ORDER BY (p.slug = ?) DESC LIMIT 1
                """, PAGE, category, slug, slug, slug));
    }

    Page getOrCreate(UUID category, String slug) {
        Page existing = findPage(category, slug);
        if (existing != null) {
            return page(existing.id(), true);
        }
        return first(jdbc.query("INSERT INTO wiki_page(category_id, slug) VALUES (?, ?) RETURNING *", PAGE,
                category, slug));
    }

    List<Evidence> evidence(UUID id, int version, boolean visible) {
        if (visible) {
            return jdbc.query("""
                    SELECT * FROM wiki_visible_evidence WHERE page_id = ? AND version = ?
                    ORDER BY block_number, position
                    """, EVIDENCE, id, version);
        }
        return jdbc.query("""
                SELECT e.*, coalesce(d.published_title, d.title) AS document_title FROM wiki_evidence e
                JOIN kb_document d ON d.id = e.document_id
                WHERE e.page_id = ? AND e.version = ? ORDER BY e.block_number, e.position
                """, EVIDENCE, id, version);
    }

    Version version(UUID id, int version) {
        List<Evidence> sources = evidence(id, version, false);
        return first(jdbc.query("SELECT * FROM wiki_version WHERE page_id = ? AND version = ?",
                (rs, n) -> WikiRows.version(rs, sources), id, version));
    }

    List<Version> history(UUID id) {
        return jdbc.query("SELECT version FROM wiki_version WHERE page_id = ? ORDER BY version DESC LIMIT 100",
                (rs, n) -> rs.getInt(1), id).stream().map(number -> version(id, number)).toList();
    }

    List<Review> reviews(UUID category) {
        return jdbc.query("""
                SELECT p.*, v.version FROM wiki_version v JOIN wiki_page p ON p.id = v.page_id
                WHERE p.category_id = ? AND v.state = 'REVIEW' ORDER BY v.created_at DESC LIMIT 100
                """, (rs, n) -> new ReviewRef(PAGE.mapRow(rs, n), rs.getInt("version")), category).stream()
                .map(ref -> new Review(ref.page(), version(ref.page().id(), ref.number()))).toList();
    }

    private record ReviewRef(Page page, int number) {
    }

    List<Link> links(UUID id, boolean backwards) {
        String statement = backwards ? """
                SELECT page_id AS id, page_slug AS slug, page_title AS title FROM wiki_visible_link
                WHERE target_id = ? ORDER BY title LIMIT 100
                """ : """
                SELECT target_id AS id, target_slug AS slug, target_title AS title FROM wiki_visible_link
                WHERE page_id = ? ORDER BY title LIMIT 100
                """;
        return jdbc.query(statement, (rs, n) -> new Link(uuid(rs, "id"), rs.getString("slug"), rs.getString("title")), id);
    }

    List<Change> changes(UUID category) {
        return jdbc.query("""
                SELECT * FROM wiki_visible_change WHERE category_id = ?
                ORDER BY published_at DESC, page_id, version DESC LIMIT 100
                """, (rs, n) -> new Change(uuid(rs, "page_id"), rs.getString("slug"), rs.getString("title"),
                rs.getInt("version"), rs.getString("origin"), instant(rs, "published_at")), category);
    }

    List<Source> sourceChunks(UUID category, UUID document, int limit, int offset) {
        return jdbc.query(SOURCE_COLUMNS + """
                WHERE d.category_id = ? AND d.id = ? ORDER BY c.chunk_index LIMIT ? OFFSET ?
                """, SOURCE, category, document, limit, offset);
    }

    List<Source> lockSources(UUID category, List<UUID> chunks) {
        if (chunks.isEmpty()) {
            return List.of();
        }
        return jdbc.query(SOURCE_COLUMNS + """
                WHERE d.category_id = ? AND c.id = ANY(?::uuid[]) ORDER BY d.id, c.id FOR SHARE OF d
                """, SOURCE, category, uuidArray(chunks));
    }

    List<Source> searchOriginal(UUID category, String term, PGvector vector, String model) {
        return jdbc.query("""
                WITH hits AS (
                    SELECT c.id, c.document_id, c.ingest_revision, c.chunk_index, c.heading_path,
                        coalesce(d.published_title, d.title) AS document_title, left(c.content, 720) AS content,
                        coalesce((SELECT sum(CASE WHEN strpos(lower(c.content), t.term) > 0 THEN 2 ELSE 0 END
                            + CASE WHEN strpos(lower(coalesce(d.published_title, d.title)), t.term) > 0 THEN 1 ELSE 0 END)
                            FROM jsonb_array_elements_text(?::jsonb) AS t(term)), 0) AS lexical,
                        CASE WHEN c.embedding_model = ? THEN 1 - (c.embedding <=> ?::vector) END AS semantic
                    FROM kb_chunk c JOIN kb_document d ON d.id = c.document_id AND d.alias_of IS NULL
                        AND d.source_type <> 'MEMO' AND d.published_ingest_revision = c.ingest_revision
                    WHERE c.category_id = ?
                )
                SELECT * FROM hits WHERE lexical > 0 OR semantic >= 0.62
                ORDER BY lexical DESC, semantic DESC NULLS LAST, document_id, chunk_index LIMIT 8
                """, SOURCE, JSON.writeValueAsString(WikiValidation.terms(term)), model, vector, category);
    }

    List<UUID> rankedEvidence(List<UUID> pages, List<String> terms) {
        if (pages.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                WITH scored AS (
                    SELECT e.chunk_id, e.page_id, e.block_number, e.position,
                        coalesce((SELECT sum(
                              CASE WHEN strpos(lower(e.quote), t.term) > 0 THEN 5 ELSE 0 END
                            + CASE WHEN strpos(lower(c.content), t.term) > 0 THEN 2 ELSE 0 END
                            + CASE WHEN strpos(lower(v.blocks ->> e.block_number), t.term) > 0 THEN 3 ELSE 0 END)
                            FROM jsonb_array_elements_text(?::jsonb) AS t(term)), 0) AS score
                    FROM wiki_visible_evidence e JOIN kb_chunk c ON c.id = e.chunk_id
                    JOIN wiki_version v ON (v.page_id, v.version) = (e.page_id, e.version)
                    WHERE e.page_id = ANY(?::uuid[])
                )
                SELECT chunk_id FROM scored GROUP BY chunk_id
                ORDER BY max(score) DESC, min(array_position(?::uuid[], page_id)), min(block_number), min(position), chunk_id
                LIMIT 8
                """, (rs, n) -> uuid(rs, "chunk_id"), JSON.writeValueAsString(terms), uuidArray(pages), uuidArray(pages));
    }

    LintRun lastLint(UUID category) {
        return first(jdbc.query("SELECT * FROM wiki_lint_run WHERE category_id = ?",
                (rs, n) -> new LintRun(instant(rs, "checked_at"), rs.getInt("pages_checked"), rs.getInt("issue_count")),
                category));
    }

    String export(UUID category) {
        return jdbc.queryForObject("""
                SELECT coalesce(string_agg(markdown, E'\\n---\\n\\n' ORDER BY (page_type = 'INDEX') DESC, title, id), '')
                FROM wiki_visible_page WHERE category_id = ?
                """, String.class, category);
    }

    List<Issue> issues(UUID category) {
        return jdbc.query("""
                SELECT page_id, slug, title, version, 'LINT' AS kind, message FROM wiki_visible_issue WHERE category_id = ?
                UNION ALL
                SELECT p.id, p.slug, stale.title, stale.version, 'STALE', '证据已过期，需绑定新版本原文'
                FROM wiki_page p
                JOIN LATERAL (
                    SELECT v.title, v.version FROM wiki_version v WHERE v.page_id = p.id AND v.state = 'STALE'
                    ORDER BY v.version DESC LIMIT 1
                ) stale ON true
                WHERE p.category_id = ? AND p.current_version IS NULL
                ORDER BY kind, title, page_id, version LIMIT 150
                """, (rs, n) -> new Issue(uuid(rs, "page_id"), rs.getString("slug"), rs.getString("title"),
                rs.getInt("version"), rs.getString("kind"), rs.getString("message")), category, category);
    }

    List<RetrievedChunk> originalChunks(List<UUID> ids, List<UUID> categories) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT c.id, d.id AS document_id, coalesce(d.published_title, d.title) AS document_title,
                    cat.name, c.chunk_index, c.heading_path, c.content, d.source_type, d.created_at
                FROM kb_chunk c
                JOIN kb_document d ON d.id = c.document_id AND d.alias_of IS NULL AND c.ingest_revision = d.published_ingest_revision
                    AND d.source_type <> 'MEMO'
                JOIN kb_category cat ON cat.id = d.category_id
                WHERE c.id = ANY(?::uuid[]) AND d.category_id = ANY(?::uuid[])
                ORDER BY array_position(?::uuid[], c.id)
                """, (rs, n) -> new RetrievedChunk(uuid(rs, "id"), uuid(rs, "document_id"), rs.getString("document_title"),
                rs.getString("name"), rs.getInt("chunk_index"), rs.getString("heading_path"), rs.getString("content"), 0,
                0.0f, SourceType.valueOf(rs.getString("source_type")), instant(rs, "created_at")),
                uuidArray(ids), uuidArray(categories), uuidArray(ids));
    }

    List<Source> chatSources(UUID message, UUID category) {
        return jdbc.query(SOURCE_COLUMNS + """
                JOIN chat_citation cc ON cc.document_id = d.id AND cc.chunk_id = c.id
                JOIN chat_message cm ON cm.id = cc.message_id AND cm.role = 'ASSISTANT' AND cm.status = 'COMPLETE'
                JOIN chat_session_category sc ON sc.session_id = cm.session_id AND sc.category_id = d.category_id
                WHERE cm.id = ? AND d.category_id = ? ORDER BY cc.rank LIMIT 8
                """, SOURCE, message, category);
    }

    String chatAnswer(UUID message) {
        return jdbc.queryForObject("SELECT content FROM chat_message WHERE id = ?", String.class, message);
    }

    Review capture(UUID message, UUID category) {
        return first(jdbc.query("""
                SELECT p.*, cc.version FROM wiki_chat_capture cc JOIN wiki_page p ON p.id = cc.page_id
                WHERE cc.message_id = ? AND cc.category_id = ?
                """, (rs, n) -> new Review(PAGE.mapRow(rs, n), version(uuid(rs, "id"), rs.getInt("version"))),
                message, category));
    }

    void addCapture(UUID message, UUID category, Version version) {
        jdbc.update("INSERT INTO wiki_chat_capture VALUES (?, ?, ?, ?)",
                message, category, version.pageId(), version.version());
    }

    int insertVersion(Page page, Draft draft, String origin, List<String> warnings, String markdown,
            PGvector vector, String model) {
        Integer version = jdbc.queryForObject("""
                UPDATE wiki_page SET last_version = last_version + 1, updated_at = now()
                WHERE id = ? RETURNING last_version
                """, Integer.class, page.id());
        jdbc.update("""
                INSERT INTO wiki_version(page_id, version, base_version, state, origin, page_type,
                    title, markdown, blocks, aliases, warnings, conflicts, embedding, embedding_model)
                VALUES (?, ?, ?, 'REVIEW', ?, ?, ?, ?, ?::jsonb,
                    ARRAY(SELECT jsonb_array_elements_text(?::jsonb)),
                    ARRAY(SELECT jsonb_array_elements_text(?::jsonb)),
                    ARRAY(SELECT jsonb_array_elements_text(?::jsonb)), ?, ?)
                """, page.id(), version, page.currentVersion(), origin, draft.pageType().name(),
                draft.title(), markdown, JSON.writeValueAsString(draft.blocks().stream().map(Block::markdown).toList()),
                JSON.writeValueAsString(draft.aliases()), JSON.writeValueAsString(warnings),
                JSON.writeValueAsString(draft.conflicts()), vector, model);
        return version;
    }

    void insertEvidence(UUID pageId, int version, List<Evidence> evidence) {
        for (int position = 0; position < evidence.size(); position++) {
            Evidence item = evidence.get(position);
            jdbc.update("""
                    INSERT INTO wiki_evidence(page_id, version, block_number, position, document_id, ingest_revision,
                        chunk_id, heading_path, chunk_index, content_hash, quote, quote_start)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, pageId, version, item.blockNumber(), position, item.documentId(), item.publishedIngestRevision(),
                    item.chunkId(), item.headingPath(), item.chunkIndex(), item.contentHash(), item.quote(), item.quoteStart());
        }
    }

    void insertLinks(UUID pageId, int version, List<String> targets) {
        for (String target : targets) {
            jdbc.update("INSERT INTO wiki_link VALUES (?, ?, ?)", pageId, version, target);
        }
    }

    void publish(Page page, int version, boolean protect) {
        jdbc.update("""
                UPDATE wiki_version SET state = 'PUBLISHED', published_at = now() WHERE page_id = ? AND version = ?
                """, page.id(), version);
        jdbc.update("""
                UPDATE wiki_page SET current_version = ?, protected = protected OR ?, updated_at = now() WHERE id = ?
                """, version, protect, page.id());
    }

    void reject(UUID pageId, int version) {
        jdbc.update("UPDATE wiki_version SET state = 'REJECTED' WHERE page_id = ? AND version = ?", pageId, version);
    }

    void updateProtection(UUID pageId, boolean protect) {
        jdbc.update("UPDATE wiki_page SET protected = ?, updated_at = now() WHERE id = ?", protect, pageId);
    }
}
