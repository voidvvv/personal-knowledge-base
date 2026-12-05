package com.zhaokx.personalkb.document.infrastructure;

import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.document.domain.SourceType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.UUID;

/**
 * kb_document 行 → Document record。
 */
public class DocumentRowMapper implements org.springframework.jdbc.core.RowMapper<Document> {

    @Override
    public Document mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new Document(
                rs.getObject("id", UUID.class),
                rs.getObject("category_id", UUID.class),
                SourceType.valueOf(rs.getString("source_type")),
                rs.getString("title"),
                DocumentStatus.valueOf(rs.getString("status")),
                rs.getString("error_code"),
                rs.getString("error_message"),
                rs.getString("file_name"),
                rs.getString("file_extension"),
                rs.getString("mime_type"),
                rs.getObject("file_size") == null ? null : rs.getLong("file_size"),
                rs.getString("storage_key"),
                rs.getString("content_sha256"),
                rs.getString("source_url"),
                rs.getString("final_url"),
                rs.getLong("char_count"),
                rs.getLong("chunk_count"),
                rs.getString("embedding_model"),
                rs.getObject("embedding_dimensions") == null ? null : rs.getInt("embedding_dimensions"),
                rs.getInt("processing_attempts"),
                rs.getInt("version"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")),
                instant(rs.getTimestamp("processed_at")));
    }

    private static java.time.Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
