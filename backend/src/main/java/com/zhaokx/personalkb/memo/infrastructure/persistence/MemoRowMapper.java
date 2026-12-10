package com.zhaokx.personalkb.memo.infrastructure.persistence;

import com.zhaokx.personalkb.memo.domain.Memo;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.RowMapper;

/**
 * 17.2.1 kb_memo 行的映射（record，不可变）。
 */
public class MemoRowMapper implements RowMapper<Memo> {

    @Override
    public Memo mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new Memo(
                rs.getObject("document_id", java.util.UUID.class),
                rs.getString("content"),
                toInstant(rs, "valid_from"),
                toInstant(rs, "valid_until"),
                toInstant(rs, "occurred_at"),
                rs.getObject("superseded_by", java.util.UUID.class),
                toInstant(rs, "superseded_at"),
                parseKind(rs.getString("kind")),
                parseOrganizeStatus(rs.getString("organize_status")),
                rs.getString("organize_suggestions"),
                toInstant(rs, "organize_updated_at"),
                rs.getBoolean("image_recognition_enabled"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"));
    }

    private static Instant toInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static MemoKind parseKind(String raw) {
        return raw == null ? null : MemoKind.valueOf(raw);
    }

    private static MemoOrganizeStatus parseOrganizeStatus(String raw) {
        return raw == null ? MemoOrganizeStatus.NONE : MemoOrganizeStatus.valueOf(raw);
    }
}
