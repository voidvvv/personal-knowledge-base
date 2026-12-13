package com.zhaokx.personalkb.wiki;

import com.zhaokx.personalkb.wiki.WikiTypes.Block;
import com.zhaokx.personalkb.wiki.WikiTypes.Citation;
import com.zhaokx.personalkb.wiki.WikiTypes.Evidence;
import com.zhaokx.personalkb.wiki.WikiTypes.Page;
import com.zhaokx.personalkb.wiki.WikiTypes.PageType;
import com.zhaokx.personalkb.wiki.WikiTypes.Source;
import com.zhaokx.personalkb.wiki.WikiTypes.Summary;
import com.zhaokx.personalkb.wiki.WikiTypes.Task;
import com.zhaokx.personalkb.wiki.WikiTypes.Version;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

final class WikiRows {

    static final JsonMapper JSON = JsonMapper.builder().build();

    static final RowMapper<Page> PAGE = (rs, n) -> new Page(uuid(rs, "id"), uuid(rs, "category_id"),
            rs.getString("slug"), rs.getObject("current_version", Integer.class), rs.getBoolean("protected"));

    static final RowMapper<Summary> SUMMARY = (rs, n) -> new Summary(uuid(rs, "id"), uuid(rs, "category_id"),
            rs.getString("slug"), rs.getInt("version"), PageType.valueOf(rs.getString("page_type")),
            rs.getString("title"), strings(rs, "aliases"), instant(rs, "published_at"));

    static final RowMapper<Source> SOURCE = (rs, n) -> new Source(uuid(rs, "id"), uuid(rs, "document_id"),
            rs.getInt("ingest_revision"), rs.getInt("chunk_index"), rs.getString("heading_path"),
            rs.getString("document_title"), rs.getString("content"));

    static final RowMapper<Evidence> EVIDENCE = (rs, n) -> new Evidence(rs.getInt("block_number"),
            uuid(rs, "document_id"), rs.getInt("ingest_revision"), uuid(rs, "chunk_id"),
            rs.getString("heading_path"), rs.getInt("chunk_index"), rs.getString("content_hash"),
            rs.getString("quote"), rs.getInt("quote_start"), rs.getString("document_title"));

    static final RowMapper<Task> TASK = (rs, n) -> new Task(uuid(rs, "id"), uuid(rs, "category_id"),
            uuid(rs, "document_id"), rs.getInt("ingest_revision"), rs.getString("state"), rs.getInt("attempts"),
            rs.getString("error_message"), rs.getString("model"), rs.getObject("prompt_tokens", Integer.class),
            rs.getObject("completion_tokens", Integer.class), instant(rs, "updated_at"));

    private WikiRows() {
    }

    static Version version(ResultSet rs, List<Evidence> evidence) throws SQLException {
        List<String> texts = new ArrayList<>();
        JSON.readTree(rs.getString("blocks")).forEach(node -> texts.add(node.asText()));
        List<Block> blocks = IntStream.range(0, texts.size()).mapToObj(index -> new Block(texts.get(index),
                evidence.stream().filter(item -> item.blockNumber() == index)
                        .map(item -> new Citation(item.chunkId(), item.quote())).toList())).toList();
        return new Version(uuid(rs, "page_id"), rs.getInt("version"), rs.getObject("base_version", Integer.class),
                rs.getString("state"), rs.getString("origin"), PageType.valueOf(rs.getString("page_type")),
                rs.getString("title"), rs.getString("markdown"), blocks, strings(rs, "aliases"),
                strings(rs, "warnings"), instant(rs, "created_at"), instant(rs, "published_at"), strings(rs, "conflicts"));
    }

    static UUID uuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        java.sql.Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static List<String> strings(ResultSet rs, String column) throws SQLException {
        return List.of((String[]) rs.getArray(column).getArray());
    }

    static String uuidArray(List<UUID> ids) {
        return "{" + String.join(",", ids.stream().map(UUID::toString).toList()) + "}";
    }

    static <T> T first(List<T> values) {
        return values.isEmpty() ? null : values.getFirst();
    }
}
