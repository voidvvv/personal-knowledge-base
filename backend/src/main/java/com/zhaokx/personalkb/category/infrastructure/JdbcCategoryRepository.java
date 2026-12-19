package com.zhaokx.personalkb.category.infrastructure;

import com.zhaokx.personalkb.category.domain.Category;
import com.zhaokx.personalkb.category.domain.CategoryRepository;
import com.zhaokx.personalkb.category.domain.CategoryUpdate;
import com.zhaokx.personalkb.category.domain.CategoryUsage;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 12.2：JdbcClient + 命名参数 + RowMapper 映射 record。
 * keyword 检索用 ILIKE（不区分大小写），通配符由调用方经 SqlLikeEscaper 转义。
 * Postgres LIKE 的默认转义字符就是反斜杠，无需显式 ESCAPE 子句。
 */
@Repository
public class JdbcCategoryRepository implements CategoryRepository {

    private static final String LIKE_MATCH = " WHERE c.name ILIKE :pattern";

    private static final String SELECT_BASE = """
            SELECT c.id, c.name, c.description, c.version, c.created_at, c.updated_at,
                   (SELECT COUNT(*) FROM kb_document d WHERE d.category_id = c.id AND d.alias_of IS NULL
                        AND d.source_type <> 'MEMO') AS document_count,
                   (SELECT COUNT(*) FROM kb_document d WHERE d.category_id = c.id AND d.alias_of IS NULL
                        AND d.status = 'READY' AND d.source_type <> 'MEMO') AS ready_document_count,
                   (SELECT COUNT(*) FROM kb_document d WHERE d.category_id = c.id AND d.alias_of IS NULL
                        AND d.source_type = 'MEMO') AS memo_count,
                   (SELECT COUNT(*) FROM kb_chunk k JOIN kb_document d ON d.id = k.document_id
                        WHERE k.category_id = c.id AND d.alias_of IS NULL) AS chunk_count
            FROM kb_category c
            """;

    private static final String ORDER_PAGE = " ORDER BY c.created_at DESC, c.id DESC LIMIT :limit OFFSET :offset";

    private final JdbcClient jdbcClient;

    public JdbcCategoryRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void insert(Category category) {
        try {
            jdbcClient.sql("""
                    INSERT INTO kb_category (id, name, description, version)
                    VALUES (:id, :name, :description, :version)
                    """)
                    .param("id", category.id())
                    .param("name", category.name())
                    .param("description", category.description())
                    .param("version", category.version())
                    .update();
        } catch (DuplicateKeyException ex) {
            // uk_category_name 唯一约束兜底并发创建
            throw new ApiException(ErrorCode.CATEGORY_NAME_DUPLICATE, "知识库名称已存在");
        }
    }

    @Override
    public Optional<Category> findById(UUID id) {
        return jdbcClient.sql(SELECT_BASE + " WHERE c.id = :id")
                .param("id", id)
                .query(new CategoryRowMapper())
                .optional();
    }

    @Override
    public boolean existsByName(String name) {
        Boolean exists = jdbcClient.sql("SELECT EXISTS(SELECT 1 FROM kb_category WHERE name = :name)")
                .param("name", name)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public List<Category> findPage(String searchPattern, int offset, int limit) {
        if (searchPattern == null) {
            return jdbcClient.sql(SELECT_BASE + ORDER_PAGE)
                    .param("limit", limit)
                    .param("offset", offset)
                    .query(new CategoryRowMapper())
                    .list();
        }
        return jdbcClient.sql(SELECT_BASE + LIKE_MATCH + ORDER_PAGE)
                .param("pattern", searchPattern)
                .param("limit", limit)
                .param("offset", offset)
                .query(new CategoryRowMapper())
                .list();
    }

    @Override
    public long countBySearchPattern(String searchPattern) {
        if (searchPattern == null) {
            return jdbcClient.sql("SELECT COUNT(*) FROM kb_category")
                    .query(Long.class)
                    .single();
        }
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM kb_category WHERE name ILIKE :pattern")
                .param("pattern", searchPattern)
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    @Override
    public boolean update(CategoryUpdate update) {
        int updated = jdbcClient.sql("""
                UPDATE kb_category
                SET name = :name, description = :description,
                    version = :expectedVersion + 1, updated_at = now()
                WHERE id = :id AND version = :expectedVersion
                """)
                .param("id", update.id())
                .param("name", update.name())
                .param("description", update.description())
                .param("expectedVersion", update.expectedVersion())
                .update();
        return updated == 1;
    }

    @Override
    public void deleteById(UUID id) {
        jdbcClient.sql("DELETE FROM kb_category WHERE id = :id")
                .param("id", id)
                .update();
    }

    @Override
    public CategoryUsage usageOf(UUID id) {
        return jdbcClient.sql("""
                SELECT (SELECT COUNT(*) FROM kb_document d WHERE d.category_id = :id
                            AND d.source_type <> 'MEMO') AS document_count,
                       (SELECT COUNT(*) FROM kb_document d WHERE d.category_id = :id
                            AND d.source_type = 'MEMO') AS memo_count,
                       (SELECT COUNT(DISTINCT s.session_id) FROM chat_session_category s
                            WHERE s.category_id = :id) AS session_count
                """)
                .param("id", id)
                .query((rs, rowNum) -> new CategoryUsage(rs.getLong("document_count"),
                        rs.getLong("memo_count"), rs.getLong("session_count")))
                .single();
    }
}
