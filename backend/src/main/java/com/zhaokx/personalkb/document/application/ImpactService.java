package com.zhaokx.personalkb.document.application;

import com.zhaokx.personalkb.category.application.CategoryService;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Rebuild the complete impact set inside the transaction that performs the destructive operation. */
@Service
public class ImpactService {
    public record Item(UUID id, String title, int generation, String status, int revisions) {}
    public record Version(UUID id, String title, int version, String state, boolean mixed, boolean current) {}
    public record Impact(String confirmation, String categoryName, List<Item> documents, List<Version> versions,
            int sessions, int citations, boolean allowed) {}

    private final JdbcTemplate jdbc;
    private final DocumentRepository repository;
    private final DocumentLifecycleService documents;
    private final CategoryService categories;

    public ImpactService(JdbcTemplate jdbc, DocumentRepository repository,
            DocumentLifecycleService documents, CategoryService categories) {
        this.jdbc = jdbc;
        this.repository = repository;
        this.documents = documents;
        this.categories = categories;
    }

    @Transactional
    public Impact preview(UUID id, boolean category, UUID destination) {
        UUID library = category ? id : repository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "文档不存在")).categoryId();
        var libraries = destination == null ? List.of(library) : List.of(library, destination);
        libraries.stream().sorted().forEach(repository::lockCategory);
        String categoryName = jdbc.query("SELECT name FROM kb_category WHERE id = ? FOR UPDATE",
                (rs, n) -> rs.getString(1), library).stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "知识库不存在"));
        String target = destination == null ? "" : jdbc.query("SELECT name FROM kb_category WHERE id = ? FOR UPDATE",
                (rs, n) -> rs.getString(1), destination).stream().findFirst().orElse("");
        if (destination != null && (destination.equals(library) || target.isEmpty())) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "请选择其他有效知识库");
        }
        var items = jdbc.query("""
                SELECT id, title, published_ingest_revision, status, current_revision
                FROM kb_document WHERE category_id = ? AND (? OR id = ?) ORDER BY id FOR UPDATE
                """, (rs, n) -> new Item(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getInt(3), rs.getString(4), rs.getInt(5)), library, category, id);
        if (!category && items.isEmpty()) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "文档已移动，请刷新");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM kb_file_attempt a JOIN kb_document d ON d.id = a.document_id
                  WHERE d.category_id = ? AND (? OR d.id = ?) AND a.state = 'BUILDING')
                """, Boolean.class, library, category, id))) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "版本更新中，请稍后重试");
        }
        if (!category && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM kb_document WHERE alias_of = ?)", Boolean.class, id))) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "请先解除关联副本，再删除或移库");
        }
        var versions = versions(library, category, id);
        var sessions = category ? jdbc.queryForList("""
                SELECT session_id FROM chat_session_category WHERE category_id = ? ORDER BY session_id FOR UPDATE
                """, UUID.class, library) : List.of();
        var citations = jdbc.queryForList("""
                SELECT c.message_id, c.rank FROM chat_citation c JOIN kb_document d ON d.id = c.document_id
                WHERE d.category_id = ? AND (? OR d.id = ?) ORDER BY c.message_id, c.rank FOR UPDATE OF c
                """, library, category, id);
        var identities = jdbc.queryForList("""
                SELECT id, version, content_sha256, current_revision, alias_of FROM kb_document
                WHERE category_id = ? AND (? OR id = ?) ORDER BY id
                """, library, category, id);
        boolean allowed = destination == null || (versions.isEmpty() && citations.isEmpty() && movable(id, destination));
        String confirmation = fingerprint(List.of(category, id, library, categoryName, String.valueOf(destination), target, allowed,
                items, identities, versions, sessions, citations).toString());
        return new Impact(confirmation, categoryName, items, versions, sessions.size(), citations.size(), allowed);
    }

    private boolean movable(UUID id, UUID destination) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM kb_document d WHERE d.id = ? AND d.source_type = 'UPLOAD'
                  AND d.status = 'READY' AND d.current_revision = 1
                  AND NOT EXISTS (SELECT 1 FROM kb_file_attempt a WHERE a.document_id = d.id)
                  AND NOT EXISTS (SELECT 1 FROM wiki_task t WHERE t.document_id = d.id)
                  AND NOT EXISTS (SELECT 1 FROM wiki_evidence e WHERE e.document_id = d.id)
                  AND NOT EXISTS (SELECT 1 FROM kb_document target WHERE target.category_id = ?
                    AND target.source_type = 'UPLOAD' AND (target.file_name = d.file_name
                      OR target.content_sha256 = d.content_sha256)))
                """, Boolean.class, id, destination));
    }

    @Transactional
    public void move(UUID id, UUID destination, String confirmation) {
        Impact impact = preview(id, false, destination);
        if (destination == null || !impact.allowed() || !impact.confirmation().equals(confirmation)) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "存在引用、任务、目标冲突或影响已变化，暂不能移库");
        }
        // Only detached, ready files are movable. Existing vectors belong to the same model and bytes.
        jdbc.update("UPDATE kb_document SET category_id = ?, version = version + 1, updated_at = now() WHERE id = ?",
                destination, id);
        jdbc.update("UPDATE kb_chunk SET category_id = ?, id = gen_random_uuid() WHERE document_id = ?", destination, id);
        jdbc.update("UPDATE kb_upload_copy_receipt SET document_id = NULL WHERE document_id = ?", id);
    }

    private List<Version> versions(UUID library, boolean category, UUID id) {
        jdbc.queryForList("""
                SELECT id FROM wiki_page p WHERE category_id = ? AND (? OR EXISTS (
                    SELECT 1 FROM wiki_evidence e WHERE e.page_id = p.id AND e.document_id = ?))
                ORDER BY id FOR UPDATE
                """, library, category, id);
        return jdbc.query("""
                SELECT p.id, v.title, v.version, v.state,
                    (SELECT count(DISTINCT e.document_id) > 1 FROM wiki_evidence e
                     WHERE (e.page_id,e.version) = (p.id,v.version)), p.current_version = v.version
                FROM wiki_page p JOIN wiki_version v ON v.page_id = p.id
                WHERE p.category_id = ? AND (? OR EXISTS (
                    SELECT 1 FROM wiki_evidence e WHERE (e.page_id,e.version) = (p.id,v.version)
                    AND e.document_id = ?))
                ORDER BY p.id,v.version FOR UPDATE OF v
                """, (rs, n) -> new Version(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
                rs.getString(4), rs.getBoolean(5), rs.getBoolean(6)), library, category, id);
    }

    @Transactional
    public void delete(UUID id, boolean category, boolean force, String confirmation) {
        Impact impact = preview(id, category, null);
        if (category && !force) {
            if (!impact.versions().isEmpty() && impact.documents().isEmpty()) {
                throw new ApiException(ErrorCode.CATEGORY_NOT_EMPTY, "知识库仍有 Wiki 版本，请查看影响");
            }
        } else if (!impact.confirmation().equals(confirmation)) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "请重新预览并确认删除，影响范围可能已变化");
        }
        if (category) {
            categories.delete(id, force);
        } else {
            documents.delete(id);
        }
    }

    private static String fingerprint(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
