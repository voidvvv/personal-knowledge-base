package com.zhaokx.personalkb.document.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.FileStorage;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Only an explicitly selected, byte-identical, unreferenced secondary can leave current retrieval. */
@Service
public class FileAliasService {
    public record Choice(UUID id, String fileName, int revision, String digest, boolean linked,
            int primaryPages, int secondaryPages, boolean allowed, String confirmation) {}

    private final JdbcTemplate jdbc;
    private final DocumentRepository documents;
    private final FileStorage storage;

    public FileAliasService(JdbcTemplate jdbc, DocumentRepository documents, FileStorage storage) {
        this.jdbc = jdbc;
        this.documents = documents;
        this.storage = storage;
    }

    @Transactional(readOnly = true)
    public List<Choice> choices(UUID primary, UUID category) {
        return jdbc.query("""
                SELECT b.id, b.file_name, b.current_revision, b.content_sha256, b.alias_of IS NOT NULL,
                    (SELECT count(DISTINCT page_id) FROM wiki_evidence WHERE document_id = a.id),
                    (SELECT count(DISTINCT page_id) FROM wiki_evidence WHERE document_id = b.id),
                    NOT EXISTS(SELECT 1 FROM wiki_task WHERE document_id = b.id)
                    AND NOT EXISTS(SELECT 1 FROM chat_citation WHERE document_id = b.id)
                    AND NOT EXISTS(SELECT 1 FROM kb_document WHERE alias_of = b.id)
                    AND NOT EXISTS(SELECT 1 FROM kb_file_attempt
                        WHERE document_id IN (a.id,b.id) AND state = 'BUILDING'),
                    a.current_revision, a.content_sha256, a.version, b.version
                FROM kb_document a JOIN kb_document b ON a.category_id = b.category_id AND a.id <> b.id
                WHERE a.id = ? AND a.category_id = ? AND a.source_type = 'UPLOAD' AND a.alias_of IS NULL
                  AND a.status = 'READY' AND b.status = 'READY' AND b.source_type = 'UPLOAD'
                  AND (b.alias_of = a.id OR (b.alias_of IS NULL AND b.content_sha256 = a.content_sha256))
                ORDER BY b.id
                """, (rs, n) -> {
            UUID id = rs.getObject(1, UUID.class);
            boolean linked = rs.getBoolean(5);
            int secondaryPages = rs.getInt(7);
            boolean allowed = linked || (secondaryPages == 0 && rs.getBoolean(8));
            String input = List.of(primary, category, id, linked, rs.getInt(3), rs.getString(4),
                    rs.getInt(6), secondaryPages, rs.getInt(9), rs.getString(10), rs.getInt(11), rs.getInt(12)).toString();
            return new Choice(id, rs.getString(2), rs.getInt(3), rs.getString(4), linked, rs.getInt(6), secondaryPages,
                    allowed, DocumentUploadService.sha256Hex(input.getBytes(StandardCharsets.UTF_8)));
        }, primary, category);
    }

    @Transactional
    public void confirm(UUID primary, UUID secondary, UUID category, boolean merge, String confirmation) {
        documents.lockCategory(category);
        if (!Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT NOT paused FROM kb_revision_control WHERE singleton FOR SHARE", Boolean.class))) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "已暂停修订写入");
        }
        List<String> keys = jdbc.queryForList("""
                SELECT storage_key FROM kb_document WHERE category_id = ? AND id IN (?,?) AND source_type = 'UPLOAD'
                ORDER BY id FOR UPDATE
                """, String.class, category, primary, secondary);
        var choice = choices(primary, category).stream().filter(candidate -> candidate.id().equals(secondary)
                && candidate.allowed() && candidate.linked() != merge && candidate.confirmation().equals(confirmation))
                .findFirst().orElseThrow(() -> new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "副本状态变化，请重新确认"));
        if (merge && (keys.size() != 2 || !identical(keys, choice.digest()))) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "无法核实两份原件，请检查文件");
        }
        jdbc.update("UPDATE kb_document SET alias_of = ?, version = version + 1, updated_at = now() WHERE id = ?",
                merge ? primary : null, secondary);
        jdbc.update("""
                INSERT INTO kb_file_alias_event(category_id, primary_document, secondary_document,
                        primary_revision, secondary_revision, merged)
                SELECT category_id, id, ?, current_revision, ?, ? FROM kb_document WHERE id = ?
                """, secondary, choice.revision(), merge, primary);
    }

    private boolean identical(List<String> keys, String digest) {
        byte[] first = storage.read(keys.getFirst());
        return digest.equals(DocumentUploadService.sha256Hex(first)) && Arrays.equals(first, storage.read(keys.getLast()));
    }
}
