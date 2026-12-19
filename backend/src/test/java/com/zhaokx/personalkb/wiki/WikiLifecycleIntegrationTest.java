package com.zhaokx.personalkb.wiki;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.wiki.WikiTypes.Block;
import com.zhaokx.personalkb.wiki.WikiTypes.Citation;
import com.zhaokx.personalkb.wiki.WikiTypes.Draft;
import com.zhaokx.personalkb.wiki.WikiTypes.Edit;
import com.zhaokx.personalkb.wiki.WikiTypes.PageType;
import com.zhaokx.personalkb.wiki.WikiTypes.Policy;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
        "app.wiki.enabled=true",
        "app.wiki.chat-enabled=true",
        // This test claims the real job itself. Keep the first scheduled poll from racing that claim.
        "app.wiki.poll-initial-delay-ms=3600000",
        "app.wiki.poll-interval-ms=3600000"
})
class WikiLifecycleIntegrationTest extends AbstractIntegrationTest {

    private static final String VECTOR = "[1," + IntStream.range(1, 1024).mapToObj(i -> "0")
            .collect(Collectors.joining(",")) + "]";
    private static final String SOURCE = "🧭 项目规范：接入基准是 WIKI-CHECK-238。";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.zhaokx.personalkb.document.application.ImpactService impacts;
    @Autowired private com.zhaokx.personalkb.document.domain.DocumentRepository documents;
    @Autowired private WikiService wiki;
    @Autowired private WikiWrites writes;
    @Autowired private WikiTaskStore tasks;
    @Autowired private WikiWorker worker;
    @Autowired private WikiChatSearch chatWiki;

    private UUID category;

    @BeforeEach
    void setup() {
        category = UUID.randomUUID();
        jdbc.update("INSERT INTO kb_category(id, name) VALUES (?, ?)", category, "Wiki integration " + category);
        wiki.updatePolicy(new Policy(category, true, true, false));
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM kb_category WHERE id = ?", category);
    }

    @Test
    void readyCompilesOnceAndPublishesOnlyAfterApproval() {
        UUID document = document("WEB");
        UUID chunk = chunk(document, 0, 0, SOURCE);
        ready(document, 0);
        var first = wiki.enqueue(document);
        assertThat(wiki.enqueue(document).id()).isEqualTo(first.id());
        var claim = tasks.claim(false);
        assertThat(claim.task().id()).isEqualTo(first.id());
        worker.compile(claim);
        assertThat(wiki.tasks(category)).singleElement().satisfies(task -> {
            assertThat(task.state()).isEqualTo("DONE");
            assertThat(task.model()).isEqualTo("mock-wiki");
            assertThat(task.promptTokens()).isPositive();
        });
        assertThat(wiki.index(category)).isEmpty();
        var review = wiki.reviews(category).getFirst();
        writes.decide(review.page().id(), review.version().version(), true);
        var page = wiki.bySlug(category, "接入规范");
        assertThat(page.sources()).singleElement().satisfies(source -> {
            assertThat(source.chunkId()).isEqualTo(chunk);
            assertThat(source.contentHash()).isEqualTo(WikiValidation.hash(SOURCE));
        });
        assertThat(wiki.search(category, "WIKI-CHECK-238", WikiVectors.Vector.MISSING)).hasSize(1);
        var matches = wiki.lookup(category, "WIKI-CHECK-238", WikiVectors.Vector.MISSING);
        assertThat(matches.pages()).hasSize(1);
        assertThat(matches.originalSources()).singleElement().satisfies(raw -> assertThat(raw.chunkId()).isEqualTo(chunk));
        assertThat(wiki.export(category)).contains("WIKI-CHECK-238");
    }

    @Test
    void rebuildRelocatesExactSourcesAndQuarantinesChangedOnes() {
        UUID document = document("WEB");
        UUID old = chunk(document, 0, 0, SOURCE);
        ready(document, 0);
        var review = writes.edit(category, new Edit(null, draft(old, "项目规范", "接入基准")), WikiVectors.Vector.MISSING);
        UUID page = review.page().id();
        writes.decide(page, review.version().version(), true);
        assertThat(wiki.detail(page).page().protectedPage()).isTrue();
        rebuild(document, 1);
        assertThat(wiki.detail(page).sources().getFirst().chunkId()).isEqualTo(old);
        jdbc.update("DELETE FROM kb_chunk WHERE id = ?", old);
        UUID changedId = chunk(document, 1, 0, SOURCE);
        ready(document, 1);
        assertThat(wiki.detail(page).sources().getFirst().chunkId()).isEqualTo(changedId);
        assertThat(wiki.detail(page).sources().getFirst().publishedIngestRevision()).isEqualTo(1);
        rebuild(document, 2);
        jdbc.update("DELETE FROM kb_chunk WHERE id = ?", changedId);
        chunk(document, 2, 0, "规范内容已更改");
        ready(document, 2);
        assertThat(wiki.index(category)).isEmpty();
        assertThat(wiki.history(page)).singleElement().satisfies(version -> assertThat(version.state()).isEqualTo("STALE"));
        assertThat(wiki.issues(category).items()).singleElement().satisfies(issue -> assertThat(issue.kind()).isEqualTo("STALE"));
        jdbc.update("DELETE FROM kb_document WHERE id = ?", document);
        assertThatThrownBy(() -> wiki.history(page)).isInstanceOf(ApiException.class);
        assertThat(wiki.tasks(category)).isEmpty();
    }

    @Test
    void duplicateBlockIsQuarantinedAndOldReviewNeverRevives() {
        UUID source = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO kb_document(id, category_id, source_type, title, status, file_name, storage_key, content_sha256)
                VALUES (?, ?, 'UPLOAD', '接入规范', 'PENDING', 'manual.txt', ?, repeat('a', 64))
                """, source, category, source.toString());
        UUID original = chunk(source, 0, 0, SOURCE);
        ready(source, 0);
        var approved = writes.edit(category, new Edit(null, draft(original, "已发布", "接入基准")), WikiVectors.Vector.MISSING);
        writes.decide(approved.page().id(), approved.version().version(), true);
        var pending = writes.edit(category, new Edit(null, draft(original, "待审核", "接入基准")), WikiVectors.Vector.MISSING);
        jdbc.update("DELETE FROM kb_chunk WHERE document_id = ?", source);
        UUID next = chunk(source, 1, 0, SOURCE);
        ready(source, 1);
        assertThat(wiki.detail(approved.page().id()).sources().getFirst().chunkId()).isEqualTo(next);
        assertThat(jdbc.queryForObject("SELECT old_chunk FROM wiki_file_mapping WHERE document_id = ?", UUID.class, source))
                .isEqualTo(original);
        assertThatThrownBy(() -> writes.decide(pending.page().id(), pending.version().version(), true))
                .isInstanceOf(ApiException.class);
        jdbc.update("DELETE FROM kb_chunk WHERE document_id = ?", source);
        chunk(source, 2, 0, SOURCE);
        chunk(source, 2, 1, SOURCE);
        ready(source, 2);
        assertThat(wiki.index(category)).isEmpty();
        jdbc.update("DELETE FROM kb_chunk WHERE document_id = ?", source);
        chunk(source, 3, 0, SOURCE);
        ready(source, 3);
        assertThat(wiki.index(category)).isEmpty();
    }

    @Test
    void reviewAndApprovalInvalidateEarlierConfirmation() {
        UUID document = document("WEB");
        UUID chunk = chunk(document, 0, 0, SOURCE);
        ready(document, 0);
        var initial = impacts.preview(document, false, null);
        var review = writes.edit(category, new Edit(null, draft(chunk, "项目规范", "接入基准")), WikiVectors.Vector.MISSING);
        assertThat(documents.wikiPageCounts(category, List.of(document))).containsEntry(document, 1L);
        assertThat(documents.wikiPageCounts(UUID.randomUUID(), List.of(document))).isEmpty();
        assertThatThrownBy(() -> impacts.delete(document, initial.confirmation())).isInstanceOf(ApiException.class);
        var pending = impacts.preview(document, false, null);
        assertThat(pending.versions()).singleElement().satisfies(v -> assertThat(v.state()).isEqualTo("REVIEW"));
        writes.decide(review.page().id(), review.version().version(), true);
        assertThatThrownBy(() -> impacts.delete(document, pending.confirmation())).isInstanceOf(ApiException.class);
        assertThat(wiki.detail(review.page().id()).sources()).hasSize(1);
    }

    @Test
    void originalChunksArePreciseAndMemoSourcesAreRejected() {
        UUID document = document("WEB");
        UUID earlier = chunk(document, 0, 0, "前置段落");
        UUID matching = chunk(document, 0, 1, SOURCE);
        ready(document, 0);
        Draft content = new Draft("项目规范", PageType.GUIDE, "项目规范", List.of("入门"),
                List.of(new Block("前言", List.of(new Citation(earlier, "前置段落"))),
                        new Block("接口编号", List.of(new Citation(matching, "WIKI-CHECK-238")))), List.of());
        var review = writes.edit(category, new Edit(null, content), WikiVectors.Vector.MISSING);
        writes.decide(review.page().id(), review.version().version(), true);
        assertThat(wiki.detail(review.page().id()).sources().getLast().quoteStart()).isEqualTo(13);
        double[] vector = new double[1024];
        assertThat(chatWiki.rerank(List.of(category), "WIKI-CHECK-238",
                "收到问题：<current_question>WIKI-CHECK-238</current_question>", vector, "fixture", List.of(), 1))
                .singleElement().satisfies(result -> assertThat(result.chunkId()).isEqualTo(matching));
        UUID memo = document("MEMO");
        UUID memoChunk = chunk(memo, 0, 0, SOURCE);
        ready(memo, 0);
        assertThat(wiki.tasks(category)).extracting(task -> task.documentId()).doesNotContain(memo);
        assertThatThrownBy(() -> writes.edit(category, new Edit(null, draft(memoChunk, "备忘副本", "接入基准")),
                WikiVectors.Vector.MISSING)).isInstanceOf(ApiException.class);
    }

    @Test
    void mixedPageRequiresFreshEvidenceAndManualApproval() {
        UUID upload = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO kb_document(id, category_id, source_type, title, status, file_name, storage_key, content_sha256)
                VALUES (?, ?, 'UPLOAD', '手册', 'PENDING', 'manual.txt', ?, repeat('a', 64))
                """, upload, category, upload.toString());
        UUID web = document("WEB");
        UUID stable = chunk(web, 0, 0, "网页原文");
        UUID old = chunk(upload, 0, 0, "旧说明");
        ready(web, 0);
        ready(upload, 0);
        var initial = writes.edit(category, new Edit(null, mixed(stable, old, "旧说明")), WikiVectors.Vector.MISSING);
        UUID page = initial.page().id();
        writes.decide(page, initial.version().version(), true);
        jdbc.update("DELETE FROM kb_chunk WHERE id = ?", old);
        UUID fresh = chunk(upload, 1, 0, "最新说明");
        ready(upload, 1);
        assertThat(wiki.index(category)).isEmpty();
        assertThatThrownBy(() -> writes.edit(category, new Edit(null, mixed(stable, old, "旧说明")),
                WikiVectors.Vector.MISSING)).isInstanceOf(ApiException.class);
        var repair = writes.edit(category, new Edit(null, mixed(stable, fresh, "最新说明")), WikiVectors.Vector.MISSING);
        assertThat(repair.page().id()).isEqualTo(page);
        assertThat(wiki.index(category)).isEmpty();
        writes.decide(page, repair.version().version(), true);
        assertThat(wiki.detail(page).sources()).extracting(source -> source.chunkId()).containsExactlyInAnyOrder(stable, fresh);
        assertThat(wiki.history(page)).extracting(version -> version.state()).containsExactlyInAnyOrder("STALE", "PUBLISHED");
    }

    private Draft mixed(UUID stable, UUID changing, String quote) {
        return new Draft("多源手册", PageType.GUIDE, "多源手册", List.of(),
                List.of(new Block("网页", List.of(new Citation(stable, "网页原文"))),
                        new Block(quote, List.of(new Citation(changing, quote)))), List.of());
    }

    private Draft draft(UUID chunkId, String slug, String quote) {
        return new Draft(slug, PageType.GUIDE, "接入规范", List.of(),
                List.of(new Block("### 规范\n\n" + SOURCE, List.of(new Citation(chunkId, quote)))), List.of());
    }

    private UUID document(String sourceType) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO kb_document(id, category_id, source_type, title, status, source_url)
                VALUES (?, ?, ?, '接入规范', 'PENDING', 'https://example.invalid/' || ?)
                """, id, category, sourceType, id.toString());
        return id;
    }

    private UUID chunk(UUID document, int revision, int index, String content) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO kb_chunk(id, document_id, category_id, chunk_index, heading_path, content,
                  char_count, embedding, embedding_model, ingest_revision)
                VALUES (?, ?, ?, ?, '范围 > 接入', ?, ?, ?::vector, 'fixture', ?)
                """, id, document, category, index, content, content.length(), VECTOR, revision);
        return id;
    }

    private void ready(UUID document, int revision) {
        jdbc.update("""
                UPDATE kb_document SET status = 'READY', ingest_revision = ?, published_ingest_revision = ? WHERE id = ?
                """, revision, revision, document);
    }

    private void rebuild(UUID document, int revision) {
        jdbc.update("UPDATE kb_document SET status = 'PROCESSING', ingest_revision = ? WHERE id = ?", revision, document);
    }
}
