package com.zhaokx.personalkb.document.infrastructure;

import com.zhaokx.personalkb.document.domain.Chunk;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;

/**
 * kb_chunk（联 kb_document 取维度）行 → Chunk record。
 */
public class ChunkRowMapper implements RowMapper<Chunk> {

    @Override
    public Chunk mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new Chunk(
                rs.getObject("id", UUID.class),
                rs.getObject("document_id", UUID.class),
                rs.getObject("category_id", UUID.class),
                rs.getInt("chunk_index"),
                rs.getString("heading_path"),
                rs.getString("content"),
                rs.getInt("char_count"),
                rs.getString("embedding_model"),
                rs.getObject("embedding_dimensions") == null ? null : rs.getInt("embedding_dimensions"),
                rs.getTimestamp("created_at").toInstant());
    }
}
