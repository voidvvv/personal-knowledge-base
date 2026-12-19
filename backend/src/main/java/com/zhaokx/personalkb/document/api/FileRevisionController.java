package com.zhaokx.personalkb.document.api;

import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import com.zhaokx.personalkb.document.application.FileRevisionService;
import com.zhaokx.personalkb.document.application.FileAliasService;
import com.zhaokx.personalkb.document.application.FileRevisionService.Base;
import com.zhaokx.personalkb.document.application.FileRevisionService.Result;
import com.zhaokx.personalkb.document.application.FileRevisionService.Snapshot;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/documents/{id}/revisions")
public class FileRevisionController {
    private final FileRevisionService revisions;

    private final FileAliasService aliases;

    private final boolean enabled;
    private final List<UUID> categories;

    public FileRevisionController(FileRevisionService revisions, FileAliasService aliases,
            @Value("${app.revisions.enabled:false}") boolean enabled,
            @Value("${app.revisions.categories:}") List<UUID> categories) {
        this.enabled = enabled;
        this.categories = categories;
        this.aliases = aliases;
        this.revisions = revisions;
    }

    private void requireWrite(UUID category) {
        if (!enabled || (!categories.isEmpty() && !categories.contains(category))) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "此知识库暂未开启修订写入");
        }
    }

    @GetMapping("/pending")
    public ApiResponse<List<FileRevisionService.Pending>> pending(@PathVariable UUID id, @RequestParam UUID categoryId,
            HttpServletRequest request) {
        return ApiResponse.ok(revisions.pending(id, categoryId), requestId(request));
    }

    @PostMapping("/pending/{operation}/cancel")
    public ApiResponse<Void> cancel(@PathVariable UUID id, @PathVariable UUID operation, @RequestParam UUID categoryId,
            HttpServletRequest request) {
        requireWrite(categoryId);
        revisions.cancel(id, categoryId, operation);
        return ApiResponse.ok(null, requestId(request));
    }

    @GetMapping("/copies")
    public ApiResponse<List<FileAliasService.Choice>> copies(@PathVariable UUID id,
            @RequestParam UUID categoryId, HttpServletRequest request) {
        return ApiResponse.ok(aliases.choices(id, categoryId), requestId(request));
    }

    @PostMapping("/copies/{secondary}")
    public ApiResponse<Void> confirm(@PathVariable UUID id, @PathVariable UUID secondary,
            @RequestParam UUID categoryId, @RequestParam boolean merge, @RequestParam String confirmation,
            HttpServletRequest request) {
        requireWrite(categoryId);
        aliases.confirm(id, secondary, categoryId, merge, confirmation);
        return ApiResponse.ok(null, requestId(request));
    }

    @GetMapping
    public ApiResponse<List<Snapshot>> list(@PathVariable UUID id, @RequestParam UUID categoryId,
            HttpServletRequest request) {
        return ApiResponse.ok(revisions.history(id, categoryId), requestId(request));
    }

    @PostMapping
    public ApiResponse<Result> update(@PathVariable UUID id, @RequestParam UUID categoryId,
            @RequestParam int baseline, @RequestParam int generation, @RequestParam UUID operation,
            @RequestParam(defaultValue = "false") boolean deferred, @RequestParam MultipartFile file,
            HttpServletRequest request) throws IOException {
        requireWrite(categoryId);
        return ApiResponse.ok(revisions.replace(new Base(id, categoryId, baseline, generation, operation),
                file.getOriginalFilename(), file.getBytes(), deferred), requestId(request));
    }

    @GetMapping("/{revision}/file")
    public ResponseEntity<byte[]> file(@PathVariable UUID id, @PathVariable int revision, @RequestParam UUID categoryId) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .contentType(MediaType.APPLICATION_OCTET_STREAM).body(revisions.download(id, categoryId, revision));
    }

    @GetMapping("/{revision}/compare")
    public ApiResponse<List<FileRevisionService.Difference>> compare(@PathVariable UUID id,
            @PathVariable int revision, @RequestParam int baseline, @RequestParam UUID categoryId, HttpServletRequest request) {
        return ApiResponse.ok(revisions.compare(id, categoryId, revision, baseline), requestId(request));
    }

    @PostMapping("/{revision}/restore")
    public ApiResponse<Result> restore(@PathVariable UUID id, @PathVariable int revision, @RequestParam UUID categoryId,
            @RequestParam int baseline, @RequestParam int generation, @RequestParam UUID operation,
            HttpServletRequest request) {
        requireWrite(categoryId);
        return ApiResponse.ok(revisions.restore(new Base(id, categoryId, baseline, generation, operation), revision),
                requestId(request));
    }

    private static String requestId(HttpServletRequest request) {
        return String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
    }
}
