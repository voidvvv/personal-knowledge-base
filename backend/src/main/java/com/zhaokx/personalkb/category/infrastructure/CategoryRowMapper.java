package com.zhaokx.personalkb.category.infrastructure;

import com.zhaokx.personalkb.category.domain.Category;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;

/**
 * kb_category 行 → Category record（含查询时聚合的统计列）。
 */
public class CategoryRowMapper implements RowMapper<Category> {

    @Override
    public Category mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new Category(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("description"),
                rs.getLong("document_count"),
                rs.getLong("ready_document_count"),
                rs.getLong("memo_count"),
                rs.getLong("chunk_count"),
                rs.getInt("version"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
