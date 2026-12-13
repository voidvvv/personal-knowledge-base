package com.zhaokx.personalkb.wiki;

import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.document.domain.SourceType;
import com.zhaokx.personalkb.wiki.WikiTypes.SearchHit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WikiChatSearch {

    private static final int MAX_WIKI_CHUNKS = 2;
    private static final Pattern ORIGINAL_ONLY = Pattern.compile(
            "备忘|日记|记下|记录时间|有效期|发生时间|当时|曾经|历史版本|原文|逐字|今天|昨天|上周|上个月|去年|\\bmemo\\b",
            Pattern.CASE_INSENSITIVE);

    private final WikiProperties properties;
    private final WikiStore store;

    WikiChatSearch(WikiProperties properties, WikiStore store) {
        this.properties = properties;
        this.store = store;
    }

    public boolean supports(String question) {
        return properties.enabled() && properties.chatEnabled() && !ORIGINAL_ONLY.matcher(question).find();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<RetrievedChunk> rerank(List<UUID> categories, String original, String rewritten,
            double[] queryVector, String model, List<RetrievedChunk> raw, int topK) {
        String lexicalRewrite = rewritten.contains("<current_question>") ? original : rewritten;
        if (!supports(original) || !supports(lexicalRewrite)) {
            return raw;
        }
        var vector = WikiVectors.vector(queryVector, model);
        String query = WikiValidation.truncate(original, 400);
        List<SearchHit> hits = store.search(categories, query, 4, vector.value(), vector.model());
        if (hits.isEmpty() && !original.equals(lexicalRewrite)) {
            query = WikiValidation.truncate(lexicalRewrite, 400);
            hits = store.search(categories, query, 4, vector.value(), vector.model());
        }
        List<UUID> evidence = store.rankedEvidence(hits.stream().map(hit -> hit.page().id()).toList(),
                WikiValidation.terms(query));
        List<RetrievedChunk> sourced = store.originalChunks(evidence, categories);
        return blend(raw, sourced, topK);
    }

    static List<RetrievedChunk> blend(List<RetrievedChunk> raw, List<RetrievedChunk> sourced, int topK) {
        if (sourced.isEmpty()) {
            return raw;
        }
        int memoCount = (int) raw.stream().filter(chunk -> chunk.sourceType() == SourceType.MEMO).count();
        int wikiLimit = Math.max(0, Math.min(MAX_WIKI_CHUNKS, topK - memoCount - (raw.size() > memoCount ? 1 : 0)));
        if (wikiLimit == 0) {
            return raw;
        }
        Set<UUID> used = new HashSet<>();
        Set<String> seenContent = new HashSet<>();
        List<RetrievedChunk> result = new ArrayList<>();
        raw.stream().filter(chunk -> chunk.sourceType() == SourceType.MEMO).forEach(chunk -> {
            used.add(chunk.chunkId());
            result.add(chunk);
        });
        raw.stream().filter(chunk -> chunk.sourceType() != SourceType.MEMO).findFirst()
                .ifPresent(chunk -> add(result, used, seenContent, chunk));
        int before = result.size();
        for (RetrievedChunk chunk : sourced) {
            if (result.size() - before == wikiLimit) {
                break;
            }
            add(result, used, seenContent, chunk);
        }
        if (result.size() == before) {
            return raw;
        }
        for (RetrievedChunk chunk : raw) {
            if (result.size() == topK) {
                break;
            }
            add(result, used, seenContent, chunk);
        }
        return List.copyOf(result);
    }

    private static void add(List<RetrievedChunk> result, Set<UUID> used, Set<String> seenContent, RetrievedChunk chunk) {
        if (used.add(chunk.chunkId()) && seenContent.add(chunk.content())) {
            result.add(chunk);
        }
    }
}
