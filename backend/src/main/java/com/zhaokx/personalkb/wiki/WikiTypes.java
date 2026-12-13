package com.zhaokx.personalkb.wiki;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class WikiTypes {

    private WikiTypes() {
    }

    public enum PageType {
        INDEX, CONCEPT, ENTITY, GUIDE, DECISION, SYNTHESIS
    }

    public record Policy(UUID categoryId, boolean enabled, boolean autoCompile, boolean autoPublish) {
    }

    public record Page(UUID id, UUID categoryId, String slug, Integer currentVersion, boolean protectedPage) {
    }

    public record Summary(UUID id, UUID categoryId, String slug, int version, PageType pageType,
            String title, List<String> aliases, Instant publishedAt) {
    }

    public record Source(UUID chunkId, UUID documentId, int revision, int chunkIndex, String headingPath,
            String documentTitle, String content) {
    }

    public record Citation(UUID chunkId, String quote) {
    }

    public record Block(String markdown, List<Citation> citations) {
    }

    public record Draft(String slug, PageType pageType, String title, List<String> aliases,
            List<Block> blocks, List<String> conflicts) {
    }

    public record Version(UUID pageId, int version, Integer baseVersion, String state, String origin, PageType pageType,
            String title, String markdown, List<Block> blocks, List<String> aliases, List<String> warnings,
            Instant createdAt, Instant publishedAt, List<String> conflicts) {
    }

    public record Evidence(int blockNumber, UUID documentId, int publishedIngestRevision, UUID chunkId,
            String headingPath, int chunkIndex, String contentHash, String quote, int quoteStart, String documentTitle) {
    }

    public record Link(UUID id, String slug, String title) {
    }

    public record Detail(Page page, Version version, List<Evidence> sources, List<Link> links, List<Link> backlinks) {
    }

    public record Review(Page page, Version version) {
    }

    public record Task(UUID id, UUID categoryId, UUID documentId, int ingestRevision, String state, int attempts,
            String errorMessage, String model, Integer promptTokens, Integer completionTokens, Instant updatedAt) {
    }

    public record Claim(Task task, UUID lease) {
    }

    public record Compilation(List<Draft> pages, String model, Integer promptTokens, Integer completionTokens) {
    }

    public record CompilerPage(String slug, PageType pageType, String title, List<String> aliases,
            String excerpt, List<String> conflicts) {
    }

    public record LintRun(Instant checkedAt, int pagesChecked, int issueCount) {
    }

    public record Issues(List<Issue> items, LintRun lastRun) {
    }

    public record Issue(UUID pageId, String slug, String title, int version, String kind, String message) {
    }

    public record Lookup(List<SearchHit> pages, List<Source> originalSources) {
    }

    public record SearchHit(Summary page, String excerpt, List<Evidence> sources) {
    }

    public record Edit(Integer baseVersion, Draft draft) {
    }

    public record DiffLine(String kind, String text) {
    }

    public record Capture(UUID categoryId, String title) {
    }

    public record Change(UUID pageId, String slug, String title, int version, String origin, Instant publishedAt) {
    }
}
