package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.api.PageResponse;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.memo.application.MemoQueryService;
import com.zhaokx.personalkb.memo.application.MemoService;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoQuery;
import com.zhaokx.personalkb.memo.domain.MemoSort;
import com.zhaokx.personalkb.memo.domain.MemoTimeParser;
import com.zhaokx.personalkb.memo.domain.MemoView;
import com.zhaokx.personalkb.memo.domain.MemoValidity;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 17.4 备忘端点（本批九个）。控制器只做三件事：校验参数、调应用服务、转换响应（12.1）。
 * 时间的入参按 17.3 解析（MemoTimeParser）；这组接口落在默认限流桶（17.4 通用约定）。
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
    private final JsonMapper jsonMapper;

    public MemoController(MemoService memoService, MemoQueryService queryService, JsonMapper jsonMapper) {
        this.memoService = memoService;
        this.queryService = queryService;
        this.jsonMapper = jsonMapper;
    }

    /** 17.4.1 保存：成功返回 201 和备忘对象，此时 processingStatus 为 PENDING、version 为 0。 */
    @PostMapping
    public ResponseEntity<ApiResponse<MemoResponse>> create(
            @RequestBody MemoCreateRequest body, HttpServletRequest request) {
        MemoView view = memoService.create(body.content(), body.categoryId(),
                parseKind(body.kind()),
                parseValidFrom(body.validFrom()), parseValidUntil(body.validUntil()),
                parseOccurredAt(body.occurredAt()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(toResponse(view), requestId(request)));
    }

    /** 17.4.1 列表：分页、keyword、validity、processingStatus、pendingSuggestion、sort。 */
    @GetMapping
    public ApiResponse<PageResponse<MemoResponse>> list(
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String validity,
            @RequestParam(required = false) String processingStatus,
            @RequestParam(required = false) Boolean pendingSuggestion,
            @RequestParam(required = false) Boolean includeArchived,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        validatePagination(page, limit);
        MemoSort memoSort = parseSort(sort);
        MemoQuery query = new MemoQuery(categoryId, contentPattern(keyword),
                parseEnum(validity, MemoValidity.class, "validity"),
                parseEnum(processingStatus, DocumentStatus.class, "processingStatus"),
                Boolean.TRUE.equals(pendingSuggestion),
                Boolean.TRUE.equals(includeArchived));
        PageResponse<MemoView> data = queryService.list(query, memoSort, page, limit);
        Instant now = Instant.now();
        List<MemoResponse> responses = data.items().stream()
                .map(item -> toResponse(item, now))
                .toList();
        return ApiResponse.ok(new PageResponse<>(responses, data.total(), data.page(), data.limit()),
                requestId(request));
    }

    /** 17.4.1 详情：编号不存在或不是备忘时 404。 */
    @GetMapping("/{id}")
    public ApiResponse<MemoResponse> get(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(toResponse(queryService.detail(id)), requestId(request));
    }

    /** 17.4.1 修改：全量替换，带版本号，409 MEMO_VERSION_CONFLICT。 */
    @PutMapping("/{id}")
    public ApiResponse<MemoResponse> update(@PathVariable UUID id,
            @RequestBody MemoUpdateRequest body, HttpServletRequest request) {
        MemoView view = memoService.update(id, body.version(), body.content(),
                parseKind(body.kind()), parseValidFrom(body.validFrom()), parseValidUntil(body.validUntil()),
                parseOccurredAt(body.occurredAt()));
        return ApiResponse.ok(toResponse(view), requestId(request));
    }

    /** 17.4.2 / docs/05 §2.1 删除：默认归档（软删除），旧备忘保持失效；成功返回 200，data 为 null。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable UUID id, HttpServletRequest request) {
        memoService.archive(id);
        return ApiResponse.ok(null, requestId(request));
    }

    /** docs/05 §2.1 恢复归档：显式动作，被取代的旧备忘仍需另走撤销取代。 */
    @PostMapping("/{id}/restore")
    public ApiResponse<MemoResponse> restore(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(toResponse(memoService.restore(id)), requestId(request));
    }

    /** docs/05 §2.1 清除正文：显式隐私动作，清除后检索永远不再命中。 */
    @PostMapping("/{id}/purge")
    public ApiResponse<MemoResponse> purge(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(toResponse(memoService.purge(id)), requestId(request));
    }

    /** docs/05 §2.3 修订历史：按版本倒序回看纠错前的原文。 */
    @GetMapping("/{id}/revisions")
    public ApiResponse<List<MemoRevisionResponse>> revisions(@PathVariable UUID id,
            HttpServletRequest request) {
        List<MemoRevisionResponse> revisions = memoService.revisions(id).stream()
                .map(MemoRevisionResponse::from)
                .toList();
        return ApiResponse.ok(revisions, requestId(request));
    }

    /** docs/05 §2.3 追加业务版本：新建一条同库备忘，不覆盖原文；是否取代由用户显式操作。 */
    @PostMapping("/{id}/versions")
    public ResponseEntity<ApiResponse<MemoResponse>> appendVersion(@PathVariable UUID id,
            @RequestBody MemoCreateRequest body, HttpServletRequest request) {
        MemoView view = memoService.appendVersion(id, body.content(), parseKind(body.kind()),
                parseValidFrom(body.validFrom()), parseValidUntil(body.validUntil()),
                parseOccurredAt(body.occurredAt()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(toResponse(view), requestId(request)));
    }

    /** 17.4.2 设或清除有效期：两条一起全量替换。 */
    @PutMapping("/{id}/validity")
    public ApiResponse<MemoResponse> updateValidity(@PathVariable UUID id,
            @RequestBody MemoValidityRequest body, HttpServletRequest request) {
        MemoView view = memoService.updateValidity(id,
                parseValidFrom(body.validFrom()), parseValidUntil(body.validUntil()));
        return ApiResponse.ok(toResponse(view), requestId(request));
    }

    /** 17.4.2 标失效：有效期至取服务器的现在；生效时间晚于现在时一并清空。 */
    @PostMapping("/{id}/invalidate")
    public ApiResponse<MemoResponse> invalidate(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(toResponse(memoService.invalidate(id)), requestId(request));
    }

    /** 17.4.2 取代：{id} 是被取代的旧备忘，四步核对按顺序做，409 MEMO_SUPERSEDE_CONFLICT。 */
    @PutMapping("/{id}/supersede")
    public ApiResponse<MemoResponse> supersede(@PathVariable UUID id,
            @RequestBody MemoSupersedeRequest body, HttpServletRequest request) {
        return ApiResponse.ok(toResponse(memoService.supersede(id, body.byMemoId())), requestId(request));
    }

    /** 17.4.2 撤销取代：两列一起清掉；没有取代关系时照样返回 200。 */
    @DeleteMapping("/{id}/supersede")
    public ApiResponse<MemoResponse> unsupersede(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(toResponse(memoService.unsupersede(id)), requestId(request));
    }

    /** 17.4 备忘对象装配：suggestions 用 JsonMapper 解析 jsonb 文本；validity 现算。 */
    private MemoResponse toResponse(MemoView view) {
        return toResponse(view, Instant.now());
    }

    private MemoResponse toResponse(MemoView view, Instant now) {
        return MemoResponse.from(view, now, parseSuggestions(view.organizeSuggestions()));
    }

    private JsonNode parseSuggestions(String raw) {
        if (raw == null || raw.isBlank()) {
            return jsonMapper.nullNode();
        }
        try {
            return jsonMapper.readTree(raw);
        } catch (RuntimeException ex) {
            // organize_suggestions 按约定是 jsonb 数组；损坏时按空数组返回，不让详情打不开
            return jsonMapper.readTree("[]");
        }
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
