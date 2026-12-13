package com.zhaokx.personalkb.wiki;

import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import com.zhaokx.personalkb.wiki.WikiTypes.Block;
import com.zhaokx.personalkb.wiki.WikiTypes.Capture;
import com.zhaokx.personalkb.wiki.WikiTypes.Change;
import com.zhaokx.personalkb.wiki.WikiTypes.Detail;
import com.zhaokx.personalkb.wiki.WikiTypes.DiffLine;
import com.zhaokx.personalkb.wiki.WikiTypes.Draft;
import com.zhaokx.personalkb.wiki.WikiTypes.Edit;
import com.zhaokx.personalkb.wiki.WikiTypes.Evidence;
import com.zhaokx.personalkb.wiki.WikiTypes.Issues;
import com.zhaokx.personalkb.wiki.WikiTypes.Lookup;
import com.zhaokx.personalkb.wiki.WikiTypes.Page;
import com.zhaokx.personalkb.wiki.WikiTypes.PageType;
import com.zhaokx.personalkb.wiki.WikiTypes.Policy;
import com.zhaokx.personalkb.wiki.WikiTypes.Review;
import com.zhaokx.personalkb.wiki.WikiTypes.SearchHit;
import com.zhaokx.personalkb.wiki.WikiTypes.Source;
import com.zhaokx.personalkb.wiki.WikiTypes.Summary;
import com.zhaokx.personalkb.wiki.WikiTypes.Task;
import com.zhaokx.personalkb.wiki.WikiTypes.Version;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/wiki")
class WikiController {

    private final WikiProperties properties;
    private final WikiService service;
    private final WikiStore store;
    private final WikiWrites writes;
    private final WikiVectors vectors;
    private final WikiCompiler compiler;

    WikiController(WikiProperties properties, WikiService service, WikiStore store, WikiWrites writes,
            WikiVectors vectors, WikiCompiler compiler) {
        this.properties = properties;
        this.service = service;
        this.store = store;
        this.writes = writes;
        this.vectors = vectors;
        this.compiler = compiler;
    }

    @GetMapping("/status")
    ApiResponse<WikiProperties> status(HttpServletRequest request) {
        return ok(properties, request);
    }

    @GetMapping("/policies")
    ApiResponse<List<Policy>> policies(HttpServletRequest request) {
        return ok(service.policies(), request);
    }

    @PutMapping("/policies/{category}")
    ApiResponse<Policy> savePolicy(@PathVariable UUID category, @RequestBody PolicyFlags flags, HttpServletRequest request) {
        return ok(service.updatePolicy(new Policy(category, flags.enabled(), flags.autoCompile(), flags.autoPublish())), request);
    }

    @GetMapping("/categories/{category}/pages")
    ApiResponse<List<Summary>> index(@PathVariable UUID category, HttpServletRequest request) {
        return ok(service.index(category), request);
    }

    @GetMapping("/categories/{category}/pages/{slug}")
    ApiResponse<Detail> slug(@PathVariable UUID category, @PathVariable String slug, HttpServletRequest request) {
        return ok(service.bySlug(category, slug), request);
    }

    @GetMapping("/categories/{category}/search")
    ApiResponse<List<SearchHit>> search(@PathVariable UUID category, @RequestParam String q, HttpServletRequest request) {
        service.requirePolicy(category, false);
        String term = WikiValidation.checked(q, 400, "关键词");
        return ok(service.search(category, term, vectors.embed(term)), request);
    }

    @GetMapping("/categories/{category}/lookup")
    ApiResponse<Lookup> lookup(@PathVariable UUID category, @RequestParam String q, HttpServletRequest request) {
        service.requirePolicy(category, false);
        String term = WikiValidation.checked(q, 400, "关键词");
        return ok(service.lookup(category, term, vectors.embed(term)), request);
    }

    @GetMapping("/categories/{category}/issues")
    ApiResponse<Issues> issues(@PathVariable UUID category, HttpServletRequest request) {
        return ok(service.issues(category), request);
    }

    @GetMapping("/categories/{category}/markdown")
    ResponseEntity<String> export(@PathVariable UUID category) {
        return attachment("wiki-" + category + ".md", service.export(category));
    }

    @GetMapping("/categories/{category}/changes")
    ApiResponse<List<Change>> changes(@PathVariable UUID category, HttpServletRequest request) {
        return ok(service.changes(category), request);
    }

    @GetMapping("/categories/{category}/reviews")
    ApiResponse<List<Review>> reviews(@PathVariable UUID category, HttpServletRequest request) {
        return ok(service.reviews(category), request);
    }

    @GetMapping("/categories/{category}/tasks")
    ApiResponse<List<Task>> tasks(@PathVariable UUID category, HttpServletRequest request) {
        return ok(service.tasks(category), request);
    }

    @GetMapping("/categories/{category}/documents/{document}/sources")
    ApiResponse<List<Source>> sourceChunks(@PathVariable UUID category, @PathVariable UUID document,
            @RequestParam(defaultValue = "0") int offset, HttpServletRequest request) {
        if (offset < 0) {
            throw WikiValidation.invalid("原文分块偏移不能为负");
        }
        return ok(service.sourceChunks(category, document, offset), request);
    }

    @PostMapping("/documents/{document}/compile")
    ApiResponse<Task> compile(@PathVariable UUID document, HttpServletRequest request) {
        return ok(service.enqueue(document), request);
    }

    @PostMapping("/tasks/{id}/retry")
    ApiResponse<Task> retry(@PathVariable UUID id, HttpServletRequest request) {
        return ok(service.retry(id), request);
    }

    @GetMapping("/pages/{id}")
    ApiResponse<Detail> detail(@PathVariable UUID id, HttpServletRequest request) {
        return ok(service.detail(id), request);
    }

    @GetMapping("/pages/{id}/history")
    ApiResponse<List<Version>> history(@PathVariable UUID id, HttpServletRequest request) {
        return ok(service.history(id), request);
    }

    @GetMapping("/pages/{id}/history/{version}/sources")
    ApiResponse<List<Evidence>> sources(@PathVariable UUID id, @PathVariable int version, HttpServletRequest request) {
        return ok(service.versionSources(id, version), request);
    }

    @GetMapping("/pages/{id}/diff")
    ApiResponse<List<DiffLine>> diff(@PathVariable UUID id, @RequestParam int from, @RequestParam int to,
            HttpServletRequest request) {
        return ok(service.diff(id, from, to), request);
    }

    @GetMapping("/pages/{id}/markdown")
    ResponseEntity<String> markdown(@PathVariable UUID id) {
        Detail detail = service.detail(id);
        return attachment(detail.page().slug() + ".md", detail.version().markdown());
    }

    private static ResponseEntity<String> attachment(String name, String markdown) {
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "markdown", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(name, StandardCharsets.UTF_8).build().toString())
                .body(markdown);
    }

    @PostMapping("/categories/{category}/edits")
    ApiResponse<Review> edit(@PathVariable UUID category, @RequestBody Edit edit, HttpServletRequest request) {
        service.requirePolicy(category, false);
        Draft normalized = WikiValidation.normalize(edit.draft());
        return ok(writes.edit(category, new Edit(edit.baseVersion(), normalized),
                vectors.embed(WikiValidation.markdown(normalized))), request);
    }

    @PostMapping("/pages/{id}/history/{version}/decision")
    ApiResponse<Review> decision(@PathVariable UUID id, @PathVariable int version, @RequestBody Decision decision,
            HttpServletRequest request) {
        return ok(writes.decide(id, version, decision.publish()), request);
    }

    @PostMapping("/pages/{id}/history/{version}/rollback")
    ApiResponse<Review> rollback(@PathVariable UUID id, @PathVariable int version, @RequestBody Rollback input,
            HttpServletRequest request) {
        return ok(writes.rollback(id, version, input.baseVersion()), request);
    }

    @PutMapping("/pages/{id}/protection")
    ApiResponse<Page> protect(@PathVariable UUID id, @RequestBody Protection input, HttpServletRequest request) {
        return ok(writes.protect(id, input.protectedPage()), request);
    }

    @PostMapping("/messages/{message}/capture")
    ApiResponse<Review> capture(@PathVariable UUID message, @RequestBody Capture capture, HttpServletRequest request) {
        UUID category = capture.categoryId();
        service.requirePolicy(category, false);
        Review existing = store.capture(message, category);
        if (existing != null) {
            return ok(existing, request);
        }
        List<Source> sources = store.chatSources(message, category);
        if (sources.isEmpty()) {
            throw WikiValidation.conflict("没有来自所选知识库的当前有效原文引用");
        }
        String hint = WikiValidation.truncate(store.chatAnswer(message), 5000);
        var context = store.compilerContext(category, sources.getFirst().documentTitle());
        List<Draft> suggestions = compiler.compile(sources, context, hint, () -> true).pages();
        if (suggestions.isEmpty()) {
            throw WikiValidation.conflict("当前原文证据不足以生成 Wiki 建议");
        }
        Draft first = suggestions.getFirst();
        String title = capture.title() == null || capture.title().isBlank() ? first.title()
                : WikiValidation.checked(capture.title(), 255, "标题");
        List<Block> blocks = suggestions.stream().flatMap(proposal -> proposal.blocks().stream())
                .distinct().limit(WikiValidation.MAX_BLOCKS).toList();
        List<String> conflicts = suggestions.stream().flatMap(proposal -> proposal.conflicts().stream())
                .distinct().limit(30).toList();
        Draft draft = WikiValidation.normalize(new Draft("conversation-" + message, PageType.SYNTHESIS, title,
                List.of(), blocks, conflicts));
        return ok(writes.capture(message, category, draft, vectors.embed(WikiValidation.markdown(draft))), request);
    }

    private static <T> ApiResponse<T> ok(T value, HttpServletRequest request) {
        return ApiResponse.ok(value, String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE)));
    }

    record PolicyFlags(boolean enabled, boolean autoCompile, boolean autoPublish) {
    }

    record Decision(boolean publish) {
    }

    record Rollback(Integer baseVersion) {
    }

    record Protection(boolean protectedPage) {
    }
}
