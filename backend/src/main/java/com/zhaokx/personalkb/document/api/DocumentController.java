package com.zhaokx.personalkb.document.api;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.api.PageResponse;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import com.zhaokx.personalkb.document.application.DocumentLifecycleService;
import com.zhaokx.personalkb.document.application.DocumentQueryService;
import com.zhaokx.personalkb.document.application.DocumentUploadService;
import com.zhaokx.personalkb.document.application.DocumentUploadService.UploadFile;
import com.zhaokx.personalkb.document.application.DocumentUploadService.UploadOutcome;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentQuery;
import com.zhaokx.personalkb.document.domain.DocumentSort;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.document.domain.SourceType;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import com.zhaokx.personalkb.document.application.ImpactService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 7.5 文档端点。控制器只做三件事：校验参数、调应用服务、转换响应（12.1）。
 */
@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

    public static final int MIN_PAGE = 1;
    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 100;
    private static final String VALIDATION_MESSAGE = "请求参数不合法";
    /** B6：multipart 内容读取失败的逐文件拒收文案（存储类错误）。 */
    static final String FILE_READ_FAILED_MESSAGE = "文件读取失败，请重新上传";

    private final ImpactService impactService;
    private final DocumentUploadService uploadService;
    private final DocumentQueryService queryService;
    private final DocumentLifecycleService lifecycleService;

    public DocumentController(DocumentUploadService uploadService, DocumentQueryService queryService,
            DocumentLifecycleService lifecycleService, ImpactService impactService) {
        this.impactService = impactService;
        this.uploadService = uploadService;
        this.queryService = queryService;
        this.lifecycleService = lifecycleService;
    }

    /** 8.1：multipart 字段 categoryId、file（可重复，最多 5 个）；202 受理。 */
    @PostMapping
    public ResponseEntity<ApiResponse<UploadResultsResponse>> upload(
            @RequestParam("categoryId") UUID categoryId,
            @RequestParam("file") List<MultipartFile> files,
            @RequestParam(required = false) List<UUID> requestIds,
            @RequestParam(required = false) UUID copyRequestId,
            @RequestParam(required = false) String copyBaseline,
            HttpServletRequest request) {
        if (requestIds != null && (copyRequestId != null || requestIds.size() != files.size()
                || requestIds.contains(null) || requestIds.stream().distinct().count() != files.size())) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "请为每个上传项提供独立请求 ID");
        }
        if ((copyRequestId == null) != (copyBaseline == null)
                || (copyBaseline != null && (files.size() != 1 || !copyBaseline.matches("[a-f0-9]{64}")))) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "独立保留需单个文件、请求 ID 和冲突基线");
        }
        List<UploadOutcome> outcomes = new ArrayList<>();
        List<UploadFile> readable = new ArrayList<>();
        // B6：multipart 读取失败的文件单独返回存储类错误，不再兜底成 0 字节文件误报"空文件无法处理"
        Map<Integer, UploadOutcome> readFailures = new java.util.LinkedHashMap<>();
        for (int i = 0; i < files.size(); i++) {
            MultipartFile file = files.get(i);
            String name = file.getOriginalFilename() == null ? "unnamed" : file.getOriginalFilename();
            try {
                readable.add(new UploadFile(name, file.getBytes(), requestIds == null ? copyRequestId : requestIds.get(i), copyBaseline));
            } catch (IOException ex) {
                readFailures.put(i, UploadOutcome.rejected(name, ErrorCode.STORAGE_ERROR, FILE_READ_FAILED_MESSAGE));
            }
        }
        if (readable.isEmpty()) {
            // 全部读取失败：逐文件返回存储错误（此时不做知识库存在性校验，见 docs/04 差异说明）
            outcomes.addAll(readFailures.values());
        } else {
            outcomes.addAll(uploadService.upload(categoryId, readable));
            for (Map.Entry<Integer, UploadOutcome> entry : readFailures.entrySet()) {
                outcomes.add(entry.getKey(), entry.getValue());
            }
        }
        var body = ApiResponse.ok(UploadResultsResponse.from(outcomes), requestId(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(body);
    }

    @GetMapping
    public ApiResponse<PageResponse<DocumentResponse>> list(
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) String sourceType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String ids,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        validatePagination(page, limit);
        DocumentSort documentSort = parseSort(sort);
        DocumentQuery query = new DocumentQuery(categoryId, parseEnum(sourceType, SourceType.class, "sourceType"),
                parseEnum(status, DocumentStatus.class, "status"), titlePattern(keyword), parseIds(ids));
        var data = queryService.list(query, documentSort, page, limit);
        Map<UUID, String> categoryNames = queryService.categoryNamesOf(
                data.items().stream().map(Document::categoryId)
                        .collect(java.util.stream.Collectors.toSet()));
        List<DocumentResponse> responses = data.items().stream()
                .map(item -> DocumentResponse.from(item, categoryNames.get(item.categoryId())))
                .toList();
        return ApiResponse.ok(new PageResponse<>(responses, data.total(), data.page(), data.limit()),
                requestId(request));
    }

    @GetMapping("/{id}")
    public ApiResponse<DocumentResponse> get(@PathVariable UUID id, HttpServletRequest request) {
        Document document = queryService.requireDocument(id);
        String categoryName = queryService.categoryNamesOf(Set.of(document.categoryId()))
                .getOrDefault(document.categoryId(), "");
        return ApiResponse.ok(DocumentResponse.from(document, categoryName), requestId(request));
    }

    @GetMapping("/{id}/text")
    public ApiResponse<TextResponse> text(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(new TextResponse(queryService.textOf(id)), requestId(request));
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable UUID id) {
        Document document = queryService.requireDocument(id);
        byte[] content = queryService.fileOf(document);
        String downloadName = document.fileName() == null ? "file" : document.fileName();
        String encoded = URLEncoder.encode(downloadName, StandardCharsets.UTF_8).replace("+", "%20");
        String asciiFallback = "download." + (document.fileExtension() == null ? "bin" : document.fileExtension());
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + asciiFallback + "\"; filename*=UTF-8''" + encoded)
                .contentType(document.mimeType() == null ? MediaType.APPLICATION_OCTET_STREAM
                        : MediaType.parseMediaType(document.mimeType()))
                .body(content);
    }

    @GetMapping("/{id}/delete-impact")
    public ApiResponse<ImpactService.Impact> impact(@PathVariable UUID id,
            @RequestParam(required = false) UUID destination,
            HttpServletRequest request) {
        return ApiResponse.ok(impactService.preview(id, false, destination), requestId(request));
    }

    @PostMapping("/{id}/move")
    public ApiResponse<Void> move(@PathVariable UUID id, @RequestParam UUID destination,
            @RequestParam(required = false) String confirmation, HttpServletRequest request) {
        impactService.move(id, destination, confirmation);
        return ApiResponse.ok(null, requestId(request));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable UUID id,
            @RequestParam(required = false) String confirmation, HttpServletRequest request) {
        impactService.delete(id, false, true, confirmation);
        return ApiResponse.ok(null, requestId(request));
    }

    @PostMapping("/{id}/retry")
    public ResponseEntity<ApiResponse<Void>> retry(@PathVariable UUID id, HttpServletRequest request) {
        lifecycleService.retry(id);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(null, requestId(request)));
    }

    @GetMapping("/{id}/chunks")
    public ApiResponse<PageResponse<ChunkResponse>> chunks(
            @PathVariable UUID id,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        validatePagination(page, limit);
        var data = queryService.chunks(id, keyword, page, limit);
        List<ChunkResponse> responses = data.items().stream().map(ChunkResponse::from).toList();
        return ApiResponse.ok(new PageResponse<>(responses, data.total(), data.page(), data.limit()),
                requestId(request));
    }

    private static void validatePagination(int page, int limit) {
        List<FieldError> problems = new ArrayList<>();
        if (page < MIN_PAGE) {
            problems.add(new FieldError("page", "page 从 1 开始"));
        }
        if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
            problems.add(new FieldError("limit", "limit 取值 1 到 100"));
        }
        if (!problems.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, VALIDATION_MESSAGE, problems);
        }
    }

    private static DocumentSort parseSort(String sort) {
        try {
            return DocumentSort.from(sort, DocumentSort.CREATED_AT_DESC);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, VALIDATION_MESSAGE,
                    List.of(new FieldError("sort", "sort 只支持 createdAt,desc 或 createdAt,asc")));
        }
    }

    private static <E extends Enum<E>> E parseEnum(String raw, Class<E> type, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, raw.trim());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, VALIDATION_MESSAGE,
                    List.of(new FieldError(field, field + " 取值不合法: " + raw)));
        }
    }

    private static String titlePattern(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return "%" + com.zhaokx.personalkb.common.util.SqlLikeEscaper.escape(keyword.trim()) + "%";
    }

    /** 7.5：ids 逗号分隔，最多 50 个（轮询用）。 */
    private static List<UUID> parseIds(String ids) {
        if (ids == null || ids.isBlank()) {
            return List.of();
        }
        String[] parts = ids.split(",");
        if (parts.length > DocumentQueryService.MAX_IDS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, VALIDATION_MESSAGE,
                    List.of(new FieldError("ids", "ids 最多 " + DocumentQueryService.MAX_IDS + " 个")));
        }
        List<UUID> parsed = new ArrayList<>();
        for (String part : parts) {
            try {
                parsed.add(UUID.fromString(part.trim()));
            } catch (IllegalArgumentException ex) {
                throw new ApiException(ErrorCode.BAD_REQUEST, "参数类型不合法: ids");
            }
        }
        return List.copyOf(parsed);
    }

    private static String requestId(HttpServletRequest request) {
        return String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
    }
}
