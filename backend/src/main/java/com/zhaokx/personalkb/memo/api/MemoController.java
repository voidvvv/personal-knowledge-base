package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.api.PageResponse;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.memo.application.MemoImageRecognitionService;
import com.zhaokx.personalkb.memo.application.MemoImageService;
import com.zhaokx.personalkb.memo.application.MemoQueryService;
import com.zhaokx.personalkb.memo.application.MemoService;
import com.zhaokx.personalkb.memo.application.MemoSuggestionService;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoQuery;
import com.zhaokx.personalkb.memo.domain.MemoSort;
import com.zhaokx.personalkb.memo.domain.MemoTimeParser;
import com.zhaokx.personalkb.memo.domain.MemoView;
import com.zhaokx.personalkb.memo.domain.MemoValidity;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 17.4 备忘端点。控制器只做三件事：校验参数、调应用服务、转换响应（12.1）。
 * 时间的入参按 17.3 解析（MemoTimeParser）；这组接口落在默认限流桶（17.4 通用约定）。
 * 保存与修改同时收 JSON 与 multipart/form-data（20.5；docs/06 第 5 节"现有调用方兼容"），
 * 两种收法走同一份校验、同一个响应（公共逻辑在 MemoService 与 MemoResponseAssembler）。
 */
@RestController
@RequestMapping("/api/v1/memos")
public class MemoController {

    public static final int MIN_PAGE = 1;
    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 100;
    private static final String VALIDATION_MESSAGE = "请求参数不合法";

    private final MemoService memoService;
    private final MemoQueryService queryService;
    private final MemoResponseAssembler responseAssembler;
    private final MemoSuggestionService suggestionService;
    private final MemoImageRecognitionService imageRecognitionService;

    public MemoController(MemoService memoService, MemoQueryService queryService,
            MemoResponseAssembler responseAssembler, MemoSuggestionService suggestionService,
            MemoImageRecognitionService imageRecognitionService) {
        this.memoService = memoService;
        this.queryService = queryService;
        this.responseAssembler = responseAssembler;
        this.suggestionService = suggestionService;
        this.imageRecognitionService = imageRecognitionService;
    }

    /** 17.4.1 保存（JSON 收法，现有调用方兼容）：成功返回 201，processingStatus 为 PENDING。 */
    @PostMapping
    public ResponseEntity<ApiResponse<MemoResponse>> createJson(
            @RequestBody MemoCreateRequest body, HttpServletRequest request) {
        MemoView view = memoService.create(body.content(), body.categoryId(),
                parseKind(body.kind()),
                parseValidFrom(body.validFrom()), parseValidUntil(body.validUntil()),
                parseOccurredAt(body.occurredAt()), body.imageRecognitionEnabled(), List.of());
        return created(view, request);
    }

    /**
     * 20.5 保存（multipart/form-data 收法）：17.4.1 的入参字段原样作为表单字段，
     * 图片为可重复的文件部件 images（可不带）；正文和图片至少有一样，
     * 只有图片没有文字时正文存空串、标题存"图片备忘"。
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<MemoResponse>> createForm(
            @RequestParam(required = false) String content,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) String validFrom,
            @RequestParam(required = false) String validUntil,
            @RequestParam(required = false) String occurredAt,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) Boolean imageRecognitionEnabled,
            @RequestParam(name = "images", required = false) List<MultipartFile> images,
            HttpServletRequest request) {
        MemoView view = memoService.create(content, categoryId, parseKind(kind),
                parseValidFrom(validFrom), parseValidUntil(validUntil), parseOccurredAt(occurredAt),
                imageRecognitionEnabled, toNewImages(images));
        return created(view, request);
    }

    /** 17.4.1 列表：分页、keyword、validity、processingStatus、pendingSuggestion、sort。 */
    @GetMapping
    public ApiResponse<PageResponse<MemoResponse>> list(
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String validity,
            @RequestParam(required = false) String processingStatus,
            @RequestParam(required = false) Boolean pendingSuggestion,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        validatePagination(page, limit);
        MemoSort memoSort = parseSort(sort);
        MemoQuery query = new MemoQuery(categoryId, contentPattern(keyword),
                parseEnum(validity, MemoValidity.class, "validity"),
                parseEnum(processingStatus, DocumentStatus.class, "processingStatus"),
                Boolean.TRUE.equals(pendingSuggestion));
        PageResponse<MemoView> data = queryService.list(query, memoSort, page, limit);
        List<MemoResponse> responses = responseAssembler.toListResponses(data.items());
        return ApiResponse.ok(new PageResponse<>(responses, data.total(), data.page(), data.limit()),
                requestId(request));
    }

    /** 17.4.1 详情：编号不存在或不是备忘时 404。 */
    @GetMapping("/{id}")
    public ApiResponse<MemoResponse> get(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(responseAssembler.toResponse(queryService.detail(id)), requestId(request));
    }

    /** 17.4.1 修改（JSON 收法，现有调用方兼容）：全量替换，带版本号，409 MEMO_VERSION_CONFLICT。 */
    @PutMapping("/{id}")
    public ApiResponse<MemoResponse> updateJson(@PathVariable UUID id,
            @RequestBody MemoUpdateRequest body, HttpServletRequest request) {
        return ApiResponse.ok(updateInternal(id, body.version(), body.content(), body.kind(),
                body.validFrom(), body.validUntil(), body.occurredAt(),
                body.imageRecognitionEnabled()), requestId(request));
    }

    /**
     * 20.5 修改（multipart/form-data 收法）：字段同 JSON，不带图片；
     * 图片的增减走独立的两个图片接口，图片的增删不核对也不递增版本号。
     */
    @PutMapping(value = "/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<MemoResponse> updateForm(@PathVariable UUID id,
            @RequestParam Integer version,
            @RequestParam(required = false) String content,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String validFrom,
            @RequestParam(required = false) String validUntil,
            @RequestParam(required = false) String occurredAt,
            @RequestParam(required = false) Boolean imageRecognitionEnabled,
            HttpServletRequest request) {
        return ApiResponse.ok(updateInternal(id, version, content, kind, validFrom, validUntil, occurredAt,
                imageRecognitionEnabled), requestId(request));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable UUID id, HttpServletRequest request) {
        memoService.delete(id);
        return ApiResponse.ok(null, requestId(request));
    }

    /**
     * 17.9.3 重试图片识别：只重试失败的和卡在识别中超过时限的图片；202 + 备忘对象。
     * 没有可重试的图片、或开关关闭时不调用模型，同样 202（幂等）。
     */
    @PostMapping("/{id}/image-text/retry")
    public ResponseEntity<ApiResponse<MemoResponse>> retryImageRecognition(
            @PathVariable UUID id, HttpServletRequest request) {
        MemoView view = imageRecognitionService.retry(id);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ApiResponse.ok(responseAssembler.toResponse(view), requestId(request)));
    }

    /** 17.4.2 设或清除有效期：两条一起全量替换。 */
    @PutMapping("/{id}/validity")
    public ApiResponse<MemoResponse> updateValidity(@PathVariable UUID id,
            @RequestBody MemoValidityRequest body, HttpServletRequest request) {
        MemoView view = memoService.updateValidity(id,
                parseValidFrom(body.validFrom()), parseValidUntil(body.validUntil()));
        return ApiResponse.ok(responseAssembler.toResponse(view), requestId(request));
    }

    /** 17.4.2 标失效：有效期至取服务器的现在；生效时间晚于现在时一并清空。 */
    @PostMapping("/{id}/invalidate")
    public ApiResponse<MemoResponse> invalidate(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(responseAssembler.toResponse(memoService.invalidate(id)), requestId(request));
    }

    /** 17.4.2 取代：{id} 是被取代的旧备忘，四步核对按顺序做，409 MEMO_SUPERSEDE_CONFLICT。 */
    @PutMapping("/{id}/supersede")
    public ApiResponse<MemoResponse> supersede(@PathVariable UUID id,
            @RequestBody MemoSupersedeRequest body, HttpServletRequest request) {
        return ApiResponse.ok(responseAssembler.toResponse(memoService.supersede(id, body.byMemoId())),
                requestId(request));
    }

    /** 17.4.2 撤销取代：两列一起清掉；没有取代关系时照样返回 200。 */
    @DeleteMapping("/{id}/supersede")
    public ApiResponse<MemoResponse> unsupersede(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(responseAssembler.toResponse(memoService.unsupersede(id)), requestId(request));
    }

    /**
     * 17.8.4 采纳一项整理建议：type 取 kind / validity / supersede，成功返回 200 和更新后的备忘对象。
     * type 不存在或没有这一类建议 404；已采纳/忽略过 409 MEMO_SUGGESTION_CONFLICT；
     * 采纳取代复核不过 409 MEMO_SUPERSEDE_CONFLICT。
     */
    @PostMapping("/{id}/suggestions/{type}/adopt")
    public ApiResponse<MemoResponse> adoptSuggestion(@PathVariable UUID id, @PathVariable String type,
            HttpServletRequest request) {
        return ApiResponse.ok(responseAssembler.toResponse(suggestionService.adopt(id, type)),
                requestId(request));
    }

    /** 17.8.4 忽略一项整理建议：只标该项已忽略，备忘本身不变。 */
    @PostMapping("/{id}/suggestions/{type}/ignore")
    public ApiResponse<MemoResponse> ignoreSuggestion(@PathVariable UUID id, @PathVariable String type,
            HttpServletRequest request) {
        return ApiResponse.ok(responseAssembler.toResponse(suggestionService.ignore(id, type)),
                requestId(request));
    }

    // ---------- 公共 ----------

    private ResponseEntity<ApiResponse<MemoResponse>> created(MemoView view, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(responseAssembler.toResponse(view), requestId(request)));
    }

    /** 修改的公共逻辑：JSON 与表单两种收法走同一份校验（MemoService）与同一个响应。 */
    private MemoResponse updateInternal(UUID id, Integer version, String content, String kind,
            String validFrom, String validUntil, String occurredAt, Boolean imageRecognitionEnabled) {
        MemoView view = memoService.update(id, version, content, parseKind(kind),
                parseValidFrom(validFrom), parseValidUntil(validUntil), parseOccurredAt(occurredAt),
                imageRecognitionEnabled);
        return responseAssembler.toResponse(view);
    }

    /** 20.5：multipart 的 images 部件 → 字节；部件读取失败按请求格式错误（400）返回。 */
    private static List<MemoImageService.NewMemoImage> toNewImages(List<MultipartFile> images) {
        if (images == null || images.isEmpty()) {
            return List.of();
        }
        return images.stream()
                .map(file -> {
                    try {
                        return new MemoImageService.NewMemoImage(file.getBytes());
                    } catch (IOException ex) {
                        throw new ApiException(ErrorCode.BAD_REQUEST, "图片文件读取失败，请重试");
                    }
                })
                .toList();
    }

    private static String contentPattern(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return "%" + com.zhaokx.personalkb.common.util.SqlLikeEscaper.escape(keyword.trim()) + "%";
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

    private static MemoSort parseSort(String sort) {
        try {
            return MemoSort.from(sort, MemoSort.RECORDED_AT_DESC);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, VALIDATION_MESSAGE,
                    List.of(new FieldError("sort", "sort 只支持 recordedAt,desc 或 recordedAt,asc")));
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

    private static MemoKind parseKind(String raw) {
        return parseEnum(raw, MemoKind.class, "kind");
    }

    private static Instant parseValidFrom(String raw) {
        return parseTime(raw, "validFrom", false);
    }

    private static Instant parseValidUntil(String raw) {
        return parseTime(raw, "validUntil", true);
    }

    /** docs/05 §8：事件时间；只给日期按北京时间当天零点（事件发生在哪天，不推断时刻）。 */
    private static Instant parseOccurredAt(String raw) {
        return parseTime(raw, "occurredAt", false);
    }

    private static Instant parseTime(String raw, String field, boolean endOfDay) {
        try {
            return endOfDay
                    ? MemoTimeParser.parseValidUntil(raw, field)
                    : MemoTimeParser.parseValidFrom(raw, field);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, VALIDATION_MESSAGE,
                    List.of(new FieldError(field, ex.getMessage())));
        }
    }

    private static String requestId(HttpServletRequest request) {
        return String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
    }
}
