package com.zhaokx.personalkb.document.infrastructure;

import com.zhaokx.personalkb.document.domain.CategoryDocumentKey;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentQuery;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.DocumentSort;
import com.zhaokx.personalkb.document.domain.SourceType;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 12.2：JdbcClient + 命名参数 + RowMapper 直接映射 record。
 * 筛选条件全部命名参数化，排序走 DocumentSort 白名单。
 */
@Repository
public class JdbcDocumentRepository implements DocumentRepository {

    private static final String SELECT_BASE = "SELECT * FROM kb_document";
    private static final String SUPPORTED_STATUS_COLUMN = "status";

    private final JdbcClient jdbcClient;
    private final DocumentRowMapper rowMapper = new DocumentRowMapper();

    public JdbcDocumentRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void insert(Document document) {
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status,
                    file_name, file_extension, mime_type, file_size, storage_key, content_sha256,
                    source_url, final_url, error_code, error_message)
                VALUES (:id, :categoryId, :sourceType, :title, :status,
                    :fileName, :fileExtension, :mimeType, :fileSize, :storageKey, :contentSha256,
                    :sourceUrl, :finalUrl, :errorCode, :errorMessage)
                """)
                .param("id", document.id())
                .param("categoryId", document.categoryId())
                .param("sourceType", document.sourceType().name())
                .param("title", document.title())
                .param("status", document.status().name())
                .param("fileName", document.fileName())
                .param("fileExtension", document.fileExtension())
                .param("mimeType", document.mimeType())
                .param("fileSize", document.fileSize())
                .param("storageKey", document.storageKey())
                .param("contentSha256", document.contentSha256())
                .param("sourceUrl", document.sourceUrl())
                .param("finalUrl", document.finalUrl())
                .param("errorCode", document.errorCode())
                .param("errorMessage", document.errorMessage())
                .update();
    }

    @Override
    public Optional<Document> findById(UUID id) {
        return jdbcClient.sql(SELECT_BASE + " WHERE id = :id AND alias_of IS NULL")
                .param("id", id)
                .query(rowMapper)
                .optional();
    }

    @Override
    public java.util.Map<UUID, Long> wikiPageCounts(UUID categoryId, List<UUID> ids) {
        if (ids.isEmpty()) {
            return java.util.Map.of();
        }
        var counts = new java.util.HashMap<UUID, Long>();
        jdbcClient.sql("""
                SELECT e.document_id, count(DISTINCT e.page_id) AS pages
                FROM wiki_evidence e JOIN wiki_page p ON p.id = e.page_id
                WHERE p.category_id = :category AND e.document_id IN (:ids)
                GROUP BY e.document_id
                """).param("category", categoryId).param("ids", ids)
                .query((rs, row) -> {
                    counts.put(rs.getObject(1, UUID.class), rs.getLong(2));
                    return true;
                }).list();
        return counts;
    }

    @Override
    public List<Document> uploadMatches(UUID categoryId, String name, String digest) {
        return jdbcClient.sql(SELECT_BASE + """
                 WHERE category_id = :category AND source_type = 'UPLOAD' AND alias_of IS NULL
                   AND (file_name = :name OR content_sha256 = :digest)
                 ORDER BY id FOR SHARE
                """).param("category", categoryId).param("name", name).param("digest", digest)
                .query(rowMapper).list();
    }

    @Override
    public Optional<CopyReceipt> copyReceipt(UUID categoryId, UUID requestId) {
        return jdbcClient.sql("""
                SELECT r.fingerprint, d.id FROM kb_upload_copy_receipt r
                LEFT JOIN kb_document d ON d.id = r.document_id AND d.category_id = r.category_id AND d.alias_of IS NULL
                WHERE r.category_id = ? AND r.request_id = ?
                """).params(categoryId, requestId)
                .query((rs, row) -> new CopyReceipt(rs.getString(1), rs.getObject(2, UUID.class))).optional();
    }

    @Override
    public void recordCopy(UUID categoryId, UUID requestId, String fingerprint, UUID documentId) {
        jdbcClient.sql("INSERT INTO kb_upload_copy_receipt(category_id, request_id, fingerprint, document_id) VALUES (?, ?, ?, ?)")
                .params(categoryId, requestId, fingerprint, documentId).update();
    }

    @Override
    public boolean categoryExists(UUID categoryId) {
        Boolean exists = jdbcClient.sql("SELECT EXISTS(SELECT 1 FROM kb_category WHERE id = :id)")
                .param("id", categoryId)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public long countByFilters(DocumentQuery query) {
        var criteria = FilterSql.of(query);
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM kb_document" + criteria.where())
                .params(criteria.params())
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    @Override
    public List<Document> findByFilters(DocumentQuery query, DocumentSort sort, int offset, int limit) {
        var criteria = FilterSql.of(query);
        String order = sort == DocumentSort.CREATED_AT_ASC ? " ORDER BY created_at ASC, id ASC" : " ORDER BY created_at DESC, id DESC";
        return jdbcClient.sql(SELECT_BASE + criteria.where() + order + " LIMIT :limit OFFSET :offset")
                .params(criteria.params())
                .param("limit", limit)
                .param("offset", offset)
                .query(rowMapper)
                .list();
    }

    @Override
    public List<Document> findByIds(List<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql(SELECT_BASE + " WHERE id IN (:ids) AND alias_of IS NULL")
                .param("ids", ids)
                .query(rowMapper)
                .list();
    }

    @Override
    public Optional<DocumentRepository.Claim> claimPending(UUID id) {
        return jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'PROCESSING', processing_attempts = processing_attempts + 1, updated_at = now()
                WHERE id = :id AND status = 'PENDING'
                RETURNING processing_attempts, ingest_revision
                """)
                .param("id", id)
                .query((rs, rowNum) -> new DocumentRepository.Claim(id, rs.getInt("processing_attempts"),
                        rs.getInt("ingest_revision")))
                .optional();
    }

    @Override
    public boolean markFailed(UUID id, int expectedAttempts, int expectedRevision, String errorCode,
            String errorMessage) {
        int affected = jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'FAILED', error_code = :errorCode, error_message = :errorMessage,
                    processed_at = now(), updated_at = now()
                WHERE id = :id AND status = 'PROCESSING' AND processing_attempts = :expectedAttempts
                  AND ingest_revision = :expectedRevision
                """)
                .param("id", id)
                .param("expectedAttempts", expectedAttempts)
                .param("expectedRevision", expectedRevision)
                .param("errorCode", errorCode)
                .param("errorMessage", errorMessage)
                .update();
        return affected == 1;
    }

    @Override
    public boolean markFailedIfProcessing(UUID id, String errorCode, String errorMessage) {
        int affected = jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'FAILED', error_code = :errorCode, error_message = :errorMessage,
                    processed_at = now(), updated_at = now()
                WHERE id = :id AND status = 'PROCESSING'
                """)
                .param("id", id)
                .param("errorCode", errorCode)
                .param("errorMessage", errorMessage)
                .update();
        return affected == 1;
    }

    @Override
    public void resetToPending(UUID id) {
        jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'PENDING', error_code = NULL, error_message = NULL, updated_at = now()
                WHERE id = :id
                """)
                .param("id", id)
                .update();
    }

    @Override
    public boolean isPendingWithRevisionNewerThan(UUID id, int comparedRevision) {
        Boolean exists = jdbcClient.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM kb_document
                    WHERE id = :id AND status = 'PENDING' AND ingest_revision > :comparedRevision
                )
                """)
                .param("id", id)
                .param("comparedRevision", comparedRevision)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public boolean markReady(UUID id, int expectedAttempts, int expectedRevision, long charCount, long chunkCount,
            String embeddingModel, int embeddingDimensions) {
        int affected = jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'READY', error_code = NULL, error_message = NULL,
                    char_count = :charCount, chunk_count = :chunkCount,
                    embedding_model = :embeddingModel, embedding_dimensions = :embeddingDimensions,
                    published_ingest_revision = :expectedRevision,
                    published_title = title, published_version = version,
                    published_memo_kind = (SELECT kind FROM kb_memo WHERE document_id = :id),
                    published_memo_valid_from = (SELECT valid_from FROM kb_memo WHERE document_id = :id),
                    published_memo_valid_until = (SELECT valid_until FROM kb_memo WHERE document_id = :id),
                    published_memo_occurred_at = (SELECT occurred_at FROM kb_memo WHERE document_id = :id),
                    processed_at = now(), updated_at = now()
                WHERE id = :id AND status = 'PROCESSING' AND processing_attempts = :expectedAttempts
                  AND ingest_revision = :expectedRevision
                """)
                .param("id", id)
                .param("expectedAttempts", expectedAttempts)
                .param("expectedRevision", expectedRevision)
                .param("charCount", charCount)
                .param("chunkCount", chunkCount)
                .param("embeddingModel", embeddingModel)
                .param("embeddingDimensions", embeddingDimensions)
                .update();
        return affected == 1;
    }

    @Override
    public boolean refreshProcessingHeartbeat(UUID id, int expectedAttempts, int expectedRevision) {
        int affected = jdbcClient.sql("""
                UPDATE kb_document
                SET updated_at = now()
                WHERE id = :id AND status = 'PROCESSING' AND processing_attempts = :expectedAttempts
                  AND ingest_revision = :expectedRevision
                """)
                .param("id", id)
                .param("expectedAttempts", expectedAttempts)
                .param("expectedRevision", expectedRevision)
                .update();
        return affected == 1;
    }

    @Override
    public void lockCategory(UUID categoryId) {
        jdbcClient.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", categoryId.toString())
                .query((rs, rowNum) -> 1)
                .single();
    }

    @Override
    public boolean deleteMemoDocument(UUID id) {
        return jdbcClient.sql("SELECT delete_memo_document(:id)")
                .param("id", id)
                .query(Boolean.class)
                .single();
    }

    @Override
    public boolean deleteIfNotProcessing(UUID id) {
        int affected = jdbcClient.sql("""
                DELETE FROM kb_document WHERE id = :id
                  AND source_type <> 'MEMO' AND status <> 'PROCESSING'
                """)
                .param("id", id)
                .update();
        return affected == 1;
    }

    @Override
    public int resetStaleProcessing(int staleMinutes) {
        return jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'PENDING', updated_at = now()
                WHERE status = 'PROCESSING' AND updated_at < now() - make_interval(mins => :staleMinutes)
                """)
                .param("staleMinutes", staleMinutes)
                .update();
    }

    @Override
    public int resetProcessingForRestart() {
        return jdbcClient.sql("""
                UPDATE kb_document SET status = 'PENDING', updated_at = now()
                WHERE status = 'PROCESSING'
                """)
                .update();
    }

    @Override
    public List<UUID> findPendingIds(int limit) {
        return jdbcClient.sql("SELECT id FROM kb_document WHERE status = 'PENDING' ORDER BY created_at LIMIT :limit")
                .param("limit", limit)
                .query(UUID.class)
                .list();
    }

    @Override
    public int resetFailedForAutoRetry(List<String> transientErrorCodes, int maxAttempts) {
        return jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'PENDING', error_code = NULL, error_message = NULL, updated_at = now()
                WHERE status = 'FAILED' AND processing_attempts < :maxAttempts
                  AND error_code IN (:transientErrorCodes)
                """)
                .param("maxAttempts", maxAttempts)
                .param("transientErrorCodes", transientErrorCodes)
                .update();
    }

    @Override
    public List<CategoryDocumentKey> findCategoryDocumentKeys(UUID categoryId) {
        // Same document-ID ordering as citation writers. Lock documents before
        // the category cascade, so a final ingestion transaction can finish first.
        List<CategoryDocumentKey> documents = jdbcClient.sql("""
                SELECT id, source_type, storage_key FROM kb_document
                WHERE category_id = :categoryId ORDER BY id FOR UPDATE
                """)
                .param("categoryId", categoryId)
                .query((rs, rowNum) -> new CategoryDocumentKey(rs.getObject("id", UUID.class),
                        SourceType.valueOf(rs.getString("source_type")), rs.getString("storage_key")))
                .list();
        return List.copyOf(documents);
    }

    @Override
    public java.util.Map<UUID, String> findCategoryNames(java.util.Set<UUID> categoryIds) {
        if (categoryIds.isEmpty()) {
            return java.util.Map.of();
        }
        return jdbcClient.sql("SELECT id, name FROM kb_category WHERE id IN (:ids)")
                .param("ids", categoryIds)
                .query((rs, rowNum) -> java.util.Map.entry(
                        rs.getObject("id", UUID.class), rs.getString("name")))
                .list()
                .stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(java.util.Map.Entry::getKey,
                        java.util.Map.Entry::getValue));
    }

    @Override
    public Optional<Document> findWebByCategoryAndUrl(UUID categoryId, String sourceUrl) {
        return jdbcClient.sql(SELECT_BASE
                        + " WHERE category_id = :categoryId AND source_type = 'WEB' AND source_url = :sourceUrl")
                .param("categoryId", categoryId)
                .param("sourceUrl", sourceUrl)
                .query(rowMapper)
                .optional();
    }

    @Override
    public void updateWebContentForReprocess(UUID id, String title, String finalUrl, long fileSize,
            String contentSha256) {
        jdbcClient.sql("""
                UPDATE kb_document
                SET title = :title, final_url = :finalUrl, file_size = :fileSize,
                    content_sha256 = :contentSha256, status = 'PENDING',
                    error_code = NULL, error_message = NULL,
                    processing_attempts = 0, ingest_revision = ingest_revision + 1,
                    processed_at = NULL, updated_at = now()
                WHERE id = :id
                """)
                .param("id", id)
                .param("title", title)
                .param("finalUrl", finalUrl)
                .param("fileSize", fileSize)
                .param("contentSha256", contentSha256)
                .update();
    }

    @Override
    public void markWebPageNoText(UUID id, String errorCode, String errorMessage) {
        jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'FAILED', error_code = :errorCode, error_message = :errorMessage,
                    processed_at = now(), updated_at = now()
                WHERE id = :id
                """)
                .param("id", id)
                .param("errorCode", errorCode)
                .param("errorMessage", errorMessage)
                .update();
    }

    @Override
    public boolean prepareMemoReindex(UUID id) {
        int affected = jdbcClient.sql("""
                UPDATE kb_document
                SET status = 'PENDING', error_code = NULL, error_message = NULL,
                    processing_attempts = 0, ingest_revision = ingest_revision + 1,
                    updated_at = now()
                WHERE id = :id AND source_type = 'MEMO'
                """)
                .param("id", id)
                .update();
        return affected == 1;
    }

    @Override
    public List<String> findAllStorageKeys() {
        return jdbcClient.sql("""
                SELECT storage_key FROM kb_document WHERE storage_key IS NOT NULL
                UNION SELECT storage_key FROM kb_file_revision WHERE storage_key IS NOT NULL
                UNION SELECT storage_key FROM kb_file_attempt WHERE state = 'BUILDING'
                """)
                .query(String.class)
                .list();
    }

    /** 动态筛选条件的拼接（全部命名参数，值走 params）。 */
    private record FilterSql(String where, java.util.Map<String, Object> params) {

        private static FilterSql of(DocumentQuery query) {
            List<String> conditions = new ArrayList<>();
            conditions.add("alias_of IS NULL");
            java.util.Map<String, Object> params = new java.util.HashMap<>();
            if (query.categoryId() != null) {
                conditions.add("category_id = :categoryId");
                params.put("categoryId", query.categoryId());
            }
            if (query.sourceType() != null) {
                conditions.add("source_type = :sourceType");
                params.put("sourceType", query.sourceType().name());
            } else {
                // 17.10 第 6 行：文档列表不带来源类型时不含备忘（D33 统计口径）
                conditions.add("source_type <> 'MEMO'");
            }
            if (query.status() != null) {
                conditions.add(SUPPORTED_STATUS_COLUMN + " = :status");
                params.put("status", query.status().name());
            }
            if (query.titlePattern() != null) {
                conditions.add("title ILIKE :titlePattern");
                params.put("titlePattern", query.titlePattern());
            }
            if (!query.ids().isEmpty()) {
                conditions.add("id IN (:ids)");
                params.put("ids", query.ids());
            }
            String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
            return new FilterSql(where, java.util.Map.copyOf(params));
        }
    }
}
