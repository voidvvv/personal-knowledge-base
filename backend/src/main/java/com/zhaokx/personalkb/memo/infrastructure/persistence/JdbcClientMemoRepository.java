package com.zhaokx.personalkb.memo.infrastructure.persistence;

import com.zhaokx.personalkb.memo.domain.Memo;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoQuery;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoRevision;
import com.zhaokx.personalkb.memo.domain.MemoSort;
import com.zhaokx.personalkb.memo.domain.MemoView;
import com.zhaokx.personalkb.memo.domain.MemoValidity;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 12.2：JdbcClient + 命名参数 + RowMapper 直接映射 record。
 * 备忘专属的文档行 SQL（17.5.2 条件更新、17.4.2 删除）也在本仓储，
 * 条件里带 source_type = 'MEMO'，与其他来源互不影响。
 */
@Repository
public class JdbcClientMemoRepository implements MemoRepository {

    /** 17.2.3 预置"备忘"知识库的固定编号（17.11：不做成配置项的常量）。 */
    public static final UUID PRESET_MEMO_CATEGORY_ID =
            UUID.fromString("9c4e2a7b-1f3d-4b5a-8c6e-2d7f9a1b3c5e");

    private static final String VIEW_SELECT = """
            SELECT d.id, d.category_id, c.name AS category_name, m.content,
                   d.created_at AS recorded_at, m.updated_at AS updated_at,
                   d.version, m.kind, m.valid_from, m.valid_until, m.occurred_at,
                   m.superseded_by, m.superseded_at,
                   d.status AS processing_status, d.error_code, d.error_message,
                   d.chunk_count, m.organize_status, m.organize_suggestions::text AS organize_suggestions,
                   m.archived_at, m.purged_at
            FROM kb_memo m
            JOIN kb_document d ON d.id = m.document_id
            JOIN kb_category c ON c.id = d.category_id
            """;

    private final JdbcClient jdbcClient;
    private final MemoViewRowMapper viewMapper = new MemoViewRowMapper();

    public JdbcClientMemoRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void insert(Memo memo) {
        jdbcClient.sql("""
                INSERT INTO kb_memo (document_id, content, valid_from, valid_until, occurred_at, kind)
                VALUES (:documentId, :content, :validFrom, :validUntil, :occurredAt, :kind)
                """)
                .param("documentId", memo.documentId())
                .param("content", memo.content())
                .param("validFrom", asOffsetDateTime(memo.validFrom()))
                .param("validUntil", asOffsetDateTime(memo.validUntil()))
                .param("occurredAt", asOffsetDateTime(memo.occurredAt()))
                .param("kind", memo.kind() == null ? null : memo.kind().name())
                .update();
    }

    @Override
    public Optional<Memo> findByDocumentId(UUID documentId) {
        return jdbcClient.sql("""
                        SELECT document_id, content, valid_from, valid_until, occurred_at,
                               superseded_by, superseded_at, kind, organize_status,
                               organize_suggestions::text AS organize_suggestions,
                               organize_updated_at, image_recognition_enabled,
                               created_at, updated_at
                        FROM kb_memo WHERE document_id = :id
                        """)
                .param("id", documentId)
                .query(new MemoRowMapper())
                .optional();
    }

    @Override
    public Optional<MemoView> findViewByDocumentId(UUID documentId) {
        return jdbcClient.sql(VIEW_SELECT + " WHERE m.document_id = :id")
                .param("id", documentId)
                .query(viewMapper)
                .optional();
    }

    @Override
    public List<MemoView> findByFilters(MemoQuery query, Instant asOf, MemoSort sort, int offset, int limit) {
        var criteria = FilterSql.of(query, asOf);
        String order = sort == MemoSort.RECORDED_AT_ASC
                ? " ORDER BY d.created_at ASC, d.id ASC"
                : " ORDER BY d.created_at DESC, d.id DESC";
        return jdbcClient.sql(VIEW_SELECT + criteria.where() + order + " LIMIT :limit OFFSET :offset")
                .params(criteria.params())
                .param("limit", limit)
                .param("offset", offset)
                .query(viewMapper)
                .list();
    }

    @Override
    public long countByFilters(MemoQuery query, Instant asOf) {
        var criteria = FilterSql.of(query, asOf);
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM kb_memo m JOIN kb_document d ON d.id = m.document_id"
                        + criteria.where())
                .params(criteria.params())
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    @Override
    public boolean updateDocumentRowForMemoEdit(UUID id, String newTitle, int expectedVersion) {
        int affected = jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'PENDING', error_code = NULL, error_message = NULL, title = :newTitle,
                    processing_attempts = 0, ingest_revision = ingest_revision + 1,
                    version = version + 1, updated_at = now()
                WHERE id = :id AND source_type = 'MEMO' AND version = :expectedVersion
                """)
                .param("id", id)
                .param("newTitle", newTitle)
                .param("expectedVersion", expectedVersion)
                .update();
        return affected == 1;
    }

    @Override
    public boolean deleteMemoDocument(UUID id) {
        int affected = jdbcClient.sql("DELETE FROM kb_document WHERE id = :id AND source_type = 'MEMO'")
                .param("id", id)
                .update();
        return affected == 1;
    }

    @Override
    public int clearSupersededPointingTo(UUID deletedMemoId) {
        return jdbcClient.sql("""
                UPDATE kb_memo
                SET superseded_by = NULL, superseded_at = NULL
                WHERE superseded_by = :deletedId
                """)
                .param("deletedId", deletedMemoId)
                .update();
    }

    @Override
    public void updateBody(UUID id, String content, MemoKind kind, Instant validFrom, Instant validUntil,
            Instant occurredAt) {
        jdbcClient.sql("""
                UPDATE kb_memo SET content = :content, kind = :kind,
                    valid_from = :validFrom, valid_until = :validUntil,
                    occurred_at = :occurredAt, updated_at = now()
                WHERE document_id = :id
                """)
                .param("id", id)
                .param("content", content)
                .param("kind", kind == null ? null : kind.name())
                .param("validFrom", asOffsetDateTime(validFrom))
                .param("validUntil", asOffsetDateTime(validUntil))
                .param("occurredAt", asOffsetDateTime(occurredAt))
                .update();
    }

    @Override
    public void updateValidity(UUID id, Instant validFrom, Instant validUntil) {
        jdbcClient.sql("""
                UPDATE kb_memo SET valid_from = :validFrom, valid_until = :validUntil, updated_at = now()
                WHERE document_id = :id
                """)
                .param("id", id)
                .param("validFrom", asOffsetDateTime(validFrom))
                .param("validUntil", asOffsetDateTime(validUntil))
                .update();
        // docs/05 §2.9：有效期是显式操作，立即覆盖可见性；已发布的元数据快照一起改，
        // 旧切片不会被草稿有效期影响，也不会因为等重新向量化而延迟生效。
        jdbcClient.sql("""
                UPDATE kb_document SET published_memo_valid_from = :validFrom,
                    published_memo_valid_until = :validUntil, updated_at = now()
                WHERE id = :id AND source_type = 'MEMO'
                """)
                .param("id", id)
                .param("validFrom", asOffsetDateTime(validFrom))
                .param("validUntil", asOffsetDateTime(validUntil))
                .update();
    }

    @Override
    public boolean markSuperseded(UUID id, UUID byMemoId, Instant supersededAt) {
        int affected = jdbcClient.sql("""
                UPDATE kb_memo SET superseded_by = :byMemoId, superseded_at = :supersededAt, updated_at = now()
                WHERE document_id = :id AND superseded_by IS NULL
                """)
                .param("id", id)
                .param("byMemoId", byMemoId)
                .param("supersededAt", asOffsetDateTime(supersededAt))
                .update();
        return affected == 1;
    }

    @Override
    public void clearSupersede(UUID id) {
        jdbcClient.sql("""
                UPDATE kb_memo SET superseded_by = NULL, superseded_at = NULL, updated_at = now()
                WHERE document_id = :id
                """)
                .param("id", id)
                .update();
    }

    @Override
    public boolean presetCategoryExists(UUID presetCategoryId) {
        Boolean exists = jdbcClient.sql("SELECT EXISTS(SELECT 1 FROM kb_category WHERE id = :id)")
                .param("id", presetCategoryId)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public void lockScope(UUID categoryId) {
        // 事务级 advisory lock：同一知识库的更替与相关写入串行化，提交/回滚时自动释放。
        jdbcClient.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", categoryId.toString())
                .query((rs, rowNum) -> 1)
                .single();
    }

    @Override
    public boolean supersedeChainContains(UUID startId, UUID needle) {
        Boolean found = jdbcClient.sql("""
                WITH RECURSIVE chain AS (
                    SELECT document_id, superseded_by FROM kb_memo WHERE document_id = :startId
                    UNION
                    SELECT m.document_id, m.superseded_by
                    FROM kb_memo m JOIN chain c ON m.document_id = c.superseded_by
                )
                SELECT EXISTS (SELECT 1 FROM chain WHERE document_id = :needle)
                """)
                .param("startId", startId)
                .param("needle", needle)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(found);
    }

    @Override
    public void archive(UUID id) {
        jdbcClient.sql("""
                UPDATE kb_memo SET archived_at = COALESCE(archived_at, now()), updated_at = now()
                WHERE document_id = :id
                """)
                .param("id", id)
                .update();
    }

    @Override
    public void restore(UUID id) {
        jdbcClient.sql("""
                UPDATE kb_memo SET archived_at = NULL, updated_at = now()
                WHERE document_id = :id AND purged_at IS NULL
                """)
                .param("id", id)
                .update();
    }

    @Override
    public void markPurged(UUID id, String tombstoneTitle) {
        // 锁顺序（与后台入库的最终事务一致）：先锁文档所有者行，再清关联表。
        // 后台入库先 heartbeat 锁文档行、再写解析文本/切片；这里先拿文档行，两边不会成环。
        // 文档墓碑：标题来自正文前缀，必须一起换掉；同时让已发布代号与入库代号错开，
        // 既有切片和迟到的后台任务都无法再冒充“当前版本”。状态置 READY 让巡检不再重排。
        jdbcClient.sql("""
                UPDATE kb_document SET title = :title, published_title = :title,
                    char_count = 0, chunk_count = 0,
                    status = 'READY', processing_attempts = 0, error_code = NULL, error_message = NULL,
                    ingest_revision = ingest_revision + 1, updated_at = now()
                WHERE id = :id AND source_type = 'MEMO'
                """)
                .param("id", id)
                .param("title", tombstoneTitle)
                .update();
        // 备忘本体：正文清空；归档墓碑与取代链保留（审计元数据不动）。
        jdbcClient.sql("""
                UPDATE kb_memo SET archived_at = COALESCE(archived_at, now()), purged_at = now(),
                    content = '', organize_suggestions = '[]'::jsonb, updated_at = now()
                WHERE document_id = :id
                """)
                .param("id", id)
                .update();
        // 解析文本（/documents/{id}/text 与备份读取都从这里来）。
        jdbcClient.sql("UPDATE kb_document_text SET content = '', updated_at = now() WHERE document_id = :id")
                .param("id", id)
                .update();
        // 事实只清值、证据文本；有效区间、取代关系、证据位置、记录时间与状态保留（审计元数据）。
        jdbcClient.sql("""
                UPDATE kb_memo_fact SET value_text = '', evidence_text = NULL, updated_at = now()
                WHERE document_id = :id
                """)
                .param("id", id)
                .update();
        // 修订快照只清正文，变更类型/有效期/时间等审计元数据保留。
        jdbcClient.sql("UPDATE kb_memo_revision SET content = '' WHERE document_id = :id")
                .param("id", id)
                .update();
        // 隐私：历史引用快照里的正文与标题一起清掉，避免被清除的内容继续从会话历史露出。
        // 只按 document_id 定位受影响的引用，不动任何无关聊天与消息正文。
        jdbcClient.sql("UPDATE chat_citation SET content = '', document_title = :title WHERE document_id = :id")
                .param("id", id)
                .param("title", tombstoneTitle)
                .update();
    }

    @Override
    public void insertRevision(MemoRevision revision) {
        jdbcClient.sql("""
                INSERT INTO kb_memo_revision (id, document_id, version, content, kind,
                    valid_from, valid_until, change_type, change_note)
                VALUES (:id, :documentId, :version, :content, :kind,
                    :validFrom, :validUntil, :changeType, :changeNote)
                """)
                .param("id", revision.id())
                .param("documentId", revision.documentId())
                .param("version", revision.version())
                .param("content", revision.content())
                .param("kind", revision.kind() == null ? null : revision.kind().name())
                .param("validFrom", asOffsetDateTime(revision.validFrom()))
                .param("validUntil", asOffsetDateTime(revision.validUntil()))
                .param("changeType", revision.changeType())
                .param("changeNote", revision.changeNote())
                .update();
    }

    @Override
    public List<MemoRevision> findRevisions(UUID documentId) {
        return jdbcClient.sql("""
                SELECT id, revision_no, document_id, version, content, kind, valid_from, valid_until,
                       change_type, change_note, created_at
                FROM kb_memo_revision WHERE document_id = :id
                ORDER BY revision_no DESC
                """)
                .param("id", documentId)
                .query((rs, rowNum) -> new MemoRevision(
                        rs.getObject("id", UUID.class),
                        rs.getLong("revision_no"),
                        rs.getObject("document_id", UUID.class),
                        rs.getInt("version"),
                        rs.getString("content"),
                        rs.getString("kind") == null ? null : MemoKind.valueOf(rs.getString("kind")),
                        toInstant(rs.getTimestamp("valid_from")),
                        toInstant(rs.getTimestamp("valid_until")),
                        rs.getString("change_type"),
                        rs.getString("change_note"),
                        toInstant(rs.getTimestamp("created_at"))))
                .list();
    }

    @Override
    public boolean rebuildPresetCategory(UUID presetCategoryId, String name, String description) {
        try {
            jdbcClient.sql("INSERT INTO kb_category (id, name, description, version) VALUES (:id, :name, :description, 0)")
                    .param("id", presetCategoryId)
                    .param("name", name)
                    .param("description", description)
                    .update();
            return true;
        } catch (DuplicateKeyException ex) {
            // 17.2.3：名称已被别的库占用时重建不了，返回 false，调用方记警告、应用照常启动
            return false;
        }
    }

    @Override
    public Map<UUID, String> findCategoryNames(Set<UUID> categoryIds) {
        if (categoryIds.isEmpty()) {
            return Map.of();
        }
        return jdbcClient.sql("SELECT id, name FROM kb_category WHERE id IN (:ids)")
                .param("ids", categoryIds)
                .query((rs, i) -> Map.entry(rs.getObject("id", UUID.class), rs.getString("name")))
                .list()
                .stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static java.time.OffsetDateTime asOffsetDateTime(Instant instant) {
        return instant == null ? null : java.time.OffsetDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private static Instant toInstant(java.sql.Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    /** 17.4.1 列表筛选的 SQL 组装（validity 用 :asOf 现算，排序走 MemoSort 白名单）。 */
    private record FilterSql(String where, Map<String, Object> params) {

        private static FilterSql of(MemoQuery query, Instant asOf) {
            List<String> conditions = new ArrayList<>();
            Map<String, Object> params = new HashMap<>();
            UUID categoryId = query.categoryId();
            if (categoryId != null) {
                conditions.add("d.category_id = :categoryId");
                params.put("categoryId", categoryId);
            }
            if (!query.includeArchived()) {
                conditions.add("m.archived_at IS NULL");
            }
            if (query.contentPattern() != null) {
                conditions.add("m.content ILIKE :contentPattern");
                params.put("contentPattern", query.contentPattern());
            }
            if (query.processingStatus() != null) {
                conditions.add("d.status = :processingStatus");
                params.put("processingStatus", query.processingStatus().name());
            }
            if (query.validity() != null) {
                conditions.add(validityCondition(query.validity()));
                params.put("asOf", java.time.OffsetDateTime.ofInstant(asOf, java.time.ZoneOffset.UTC));
            }
            if (query.pendingSuggestion()) {
                // 17.8.3：建议数组里至少一项 state = 'PENDING'；本批 organize_suggestions 恒为 []，恒为空结果
                conditions.add("""
                        jsonb_typeof(m.organize_suggestions) = 'array' AND EXISTS (
                            SELECT 1 FROM jsonb_array_elements(m.organize_suggestions) s
                            WHERE s->>'state' = 'PENDING')
                        """);
            }
            String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
            return new FilterSql(where, Map.copyOf(params));
        }

        /** 17.3 四种状态按序判定的 SQL 谓词；边界与 MemoValidity.compute 一致。 */
        private static String validityCondition(MemoValidity validity) {
            return switch (validity) {
                case SUPERSEDED -> "m.superseded_by IS NOT NULL";
                case EXPIRED -> "m.valid_until IS NOT NULL AND m.valid_until <= :asOf";
                case NOT_STARTED -> "m.valid_from IS NOT NULL AND m.valid_from > :asOf";
                case VALID -> """
                        NOT (m.superseded_by IS NOT NULL)
                        AND NOT (m.valid_until IS NOT NULL AND m.valid_until <= :asOf)
                        AND NOT (m.valid_from IS NOT NULL AND m.valid_from > :asOf)
                        """;
            };
        }
    }
}
