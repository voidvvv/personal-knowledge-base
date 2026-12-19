package com.zhaokx.personalkb.category.api;

import com.zhaokx.personalkb.category.application.CategoryService;
import com.zhaokx.personalkb.category.domain.Category;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.api.PageResponse;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import com.zhaokx.personalkb.document.application.ImpactService;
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

/**
 * 7.4 知识库类型端点。控制器只做三件事：校验参数、调应用服务、转换响应（12.1）。
 */
@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {

    public static final int MIN_PAGE = 1;
    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 100;
    public static final int DEFAULT_PAGE = 1;
    public static final int DEFAULT_LIMIT = 20;
    private static final String VALIDATION_MESSAGE = "请求参数不合法";

    private final ImpactService impactService;
    private final CategoryService service;

    public CategoryController(CategoryService service, ImpactService impactService) {
        this.impactService = impactService;
        this.service = service;
    }

    @GetMapping
    public ApiResponse<PageResponse<CategoryResponse>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        validatePagination(page, limit);
        var data = service.list(page, limit, keyword);
        return ApiResponse.ok(new PageResponse<>(toResponses(data.items()), data.total(), data.page(), data.limit()),
                requestId(request));
    }

    @GetMapping("/{id}")
    public ApiResponse<CategoryResponse> get(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.ok(CategoryResponse.from(service.get(id)), requestId(request));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<CategoryResponse>> create(
            @RequestBody CategoryCreateRequest createRequest, HttpServletRequest request) {
        var created = service.create(createRequest.name(), createRequest.description());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(CategoryResponse.from(created), requestId(request)));
    }

    @PutMapping("/{id}")
    public ApiResponse<CategoryResponse> update(
            @PathVariable UUID id,
            @RequestBody CategoryUpdateRequest updateRequest,
            HttpServletRequest request) {
        var updated = service.update(id, updateRequest.name(), updateRequest.description(), updateRequest.version());
        return ApiResponse.ok(CategoryResponse.from(updated), requestId(request));
    }

    @GetMapping("/{id}/delete-impact")
    public ApiResponse<ImpactService.Impact> impact(@PathVariable UUID id,
            HttpServletRequest request) {
        return ApiResponse.ok(impactService.preview(id, true, null), requestId(request));
    }

    @org.springframework.transaction.annotation.Transactional
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "false") boolean force,
            @RequestParam(required = false) String confirmation,
            HttpServletRequest request) {
        impactService.verifyDelete(id, true, force, confirmation);
        service.delete(id, force);
        return ApiResponse.ok(null, requestId(request));
    }

    private static List<CategoryResponse> toResponses(List<Category> items) {
        List<CategoryResponse> responses = new ArrayList<>();
        for (Category item : items) {
            responses.add(CategoryResponse.from(item));
        }
        return responses;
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

    private static String requestId(HttpServletRequest request) {
        return String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
    }
}
