package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import com.zhaokx.personalkb.memo.application.MemoFactService;
import com.zhaokx.personalkb.memo.domain.MemoFact;
import com.zhaokx.personalkb.memo.domain.MemoTimeParser;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 事实版本端点（docs/05 §2.4）：一条备忘可挂多条独立事实，先显式拆分/确认，确认后才生效。
 * 时间入参按 17.3 解析；历史查询把「业务有效时间」与「记录时间」分开传。
 */
@RestController
@RequestMapping("/api/v1")
public class MemoFactController {

    private final MemoFactService factService;

    public MemoFactController(MemoFactService factService) {
        this.factService = factService;
    }

    @PostMapping("/memos/{id}/facts")
    public ResponseEntity<ApiResponse<MemoFactResponse>> create(@PathVariable UUID id,
            @RequestBody MemoFactRequest body, HttpServletRequest request) {
        MemoFact fact = factService.create(id, body.subjectKey(), body.attributeKey(), body.valueType(),
                body.valueText(), parseTime(body.validFrom(), "validFrom", false),
                parseTime(body.validUntil(), "validUntil", true), body.evidenceStart(), body.evidenceEnd(),
                body.evidenceText(), Boolean.TRUE.equals(body.confirm()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(MemoFactResponse.from(fact), requestId(request)));
    }

    @GetMapping("/memos/{id}/facts")
    public ApiResponse<List<MemoFactResponse>> list(@PathVariable UUID id,
            @RequestParam(required = false) String asOfValid,
            @RequestParam(required = false) String asOfRecorded,
            HttpServletRequest request) {
        List<MemoFactResponse> facts = factService.list(id,
                        parseTime(asOfValid, "asOfValid", false),
                        parseTime(asOfRecorded, "asOfRecorded", false))
                .stream().map(MemoFactResponse::from).toList();
        return ApiResponse.ok(facts, requestId(request));
    }

    @PutMapping("/memos/{id}/facts/{factId}")
    public ApiResponse<MemoFactResponse> update(@PathVariable UUID id, @PathVariable UUID factId,
            @RequestBody MemoFactRequest body, HttpServletRequest request) {
        MemoFact fact = factService.update(id, factId, body.valueType(), body.valueText(),
                parseTime(body.validFrom(), "validFrom", false),
                parseTime(body.validUntil(), "validUntil", true), body.evidenceStart(),
                body.evidenceEnd(), body.evidenceText(), Boolean.TRUE.equals(body.confirm()));
        return ApiResponse.ok(MemoFactResponse.from(fact), requestId(request));
    }

    @PostMapping("/memos/{id}/facts/{factId}/confirm")
    public ApiResponse<MemoFactResponse> confirm(@PathVariable UUID id, @PathVariable UUID factId,
            HttpServletRequest request) {
        return ApiResponse.ok(MemoFactResponse.from(factService.confirm(id, factId)), requestId(request));
    }

    @PostMapping("/memos/{id}/facts/{factId}/retract")
    public ApiResponse<MemoFactResponse> retract(@PathVariable UUID id, @PathVariable UUID factId,
            HttpServletRequest request) {
        return ApiResponse.ok(MemoFactResponse.from(factService.retract(id, factId)), requestId(request));
    }

    /** 当前值：没有命中返回 404 MEMO_CURRENT_VALUE_MISSING，不回退旧值。 */
    @GetMapping("/memo-facts/current")
    public ApiResponse<MemoFactResponse> current(@RequestParam UUID categoryId,
            @RequestParam String subjectKey, @RequestParam String attributeKey,
            @RequestParam(required = false) String asOfValid,
            @RequestParam(required = false) String asOfRecorded,
            HttpServletRequest request) {
        MemoFact fact = factService.current(categoryId, subjectKey, attributeKey,
                parseTime(asOfValid, "asOfValid", false),
                parseTime(asOfRecorded, "asOfRecorded", false));
        return ApiResponse.ok(MemoFactResponse.from(fact), requestId(request));
    }

    /** 历史：业务有效区间求交；补录事实可见；可选记录时刻视角。 */
    @GetMapping("/memo-facts/history")
    public ApiResponse<List<MemoFactResponse>> history(@RequestParam UUID categoryId,
            @RequestParam String subjectKey, @RequestParam String attributeKey,
            @RequestParam(required = false) String validFrom,
            @RequestParam(required = false) String validUntil,
            @RequestParam(required = false) String asOfRecorded,
            HttpServletRequest request) {
        List<MemoFactResponse> facts = factService.history(categoryId, subjectKey, attributeKey,
                        parseTime(validFrom, "validFrom", false),
                        parseTime(validUntil, "validUntil", true),
                        parseTime(asOfRecorded, "asOfRecorded", false))
                .stream().map(MemoFactResponse::from).toList();
        return ApiResponse.ok(facts, requestId(request));
    }

    private static Instant parseTime(String raw, String field, boolean endOfDay) {
        try {
            return endOfDay
                    ? MemoTimeParser.parseValidUntil(raw, field)
                    : MemoTimeParser.parseValidFrom(raw, field);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "请求参数不合法",
                    List.of(new FieldError(field, ex.getMessage())));
        }
    }

    private static String requestId(HttpServletRequest request) {
        return String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
    }
}
