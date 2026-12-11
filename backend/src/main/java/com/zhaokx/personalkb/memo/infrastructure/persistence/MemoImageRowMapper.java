package com.zhaokx.personalkb.memo.infrastructure.persistence;

import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoImageRecState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;

/**
 * kb_memo_image 行 → MemoImage record（12.2：RowMapper 直接映射）。
 */
public class MemoImageRowMapper implements RowMapper<MemoImage> {

    @Override
    public MemoImage mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new MemoImage(
                rs.getObject("id", UUID.class),
                rs.getObject("document_id", UUID.class),
                rs.getInt("seq"),
                rs.getString("storage_key"),
                rs.getString("mime_type"),
                rs.getLong("byte_size"),
                MemoImageRecState.valueOf(rs.getString("rec_state")),
                rs.getString("rec_text"),
                rs.getBoolean("rec_edited"),
                rs.getString("rec_error"),
                rs.getInt("rec_attempts"),
                rs.getObject("rec_claim_token", UUID.class),
                toInstant(rs.getTimestamp("rec_claimed_at")),
                toInstant(rs.getTimestamp("rec_next_retry_at")),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")));
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
