package com.zhaokx.personalkb.memo.infrastructure.persistence;

import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.RowMapper;

/**
 * 17.4 备忘对象的联结行映射（kb_document ⋈ kb_memo ⋈ kb_category）。
 * 时间的入库约定是世界时，读出转 Instant；organize_suggestions 以 jsonb 文本携带。
 */
public class MemoViewRowMapper implements RowMapper<MemoView> {

    @Override
    public MemoView mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new MemoView(
                rs.getObject("id", java.util.UUID.class),
                rs.getObject("category_id", java.util.UUID.class),
                rs.getString("category_name"),
                rs.getString("content"),
                toInstant(rs, "recorded_at"),
                toInstant(rs, "updated_at"),
                rs.getInt("version"),
                parseKind(rs.getString("kind")),
                toInstant(rs, "valid_from"),
                toInstant(rs, "valid_until"),
                toInstant(rs, "occurred_at"),
                rs.getObject("superseded_by", java.util.UUID.class),
                toInstant(rs, "superseded_at"),
                parseStatus(rs.getString("processing_status")),
                rs.getString("error_code"),
                rs.getString("error_message"),
                rs.getLong("chunk_count"),
                parseOrganizeStatus(rs.getString("organize_status")),
                rs.getString("organize_suggestions"),
                toInstant(rs, "archived_at"),
                toInstant(rs, "purged_at"));
    }

    private static Instant toInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static MemoKind parseKind(String raw) {
        return raw == null ? null : MemoKind.valueOf(raw);
    }

    private static DocumentStatus parseStatus(String raw) {
        return raw == null ? null : DocumentStatus.valueOf(raw);
    }

    private static MemoOrganizeStatus parseOrganizeStatus(String raw) {
        return raw == null ? MemoOrganizeStatus.NONE : MemoOrganizeStatus.valueOf(raw);
    }
}
