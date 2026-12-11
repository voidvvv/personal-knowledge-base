package com.zhaokx.personalkb.document.api;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.api.FieldError;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import com.zhaokx.personalkb.document.application.DocumentQueryService;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 7.5 切片端点：向量全量数值与同库相似切片。
 */
@RestController
@RequestMapping("/api/v1/chunks")
public class ChunkController {

    public static final int DEFAULT_SIMILAR_LIMIT = 5;
    public static final int MAX_SIMILAR_LIMIT = 20;
    private static final String VALIDATION_MESSAGE = "请求参数不合法";

    private final DocumentQueryService queryService;

    public ChunkController(DocumentQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping("/{id}/vector")
    public ApiResponse<ChunkVectorResponse> vector(@PathVariable UUID id, HttpServletRequest request) {
        double[] values = queryService.vectorOf(id);
        var chunk = queryService.chunkOf(id);
        String model = chunk.embeddingModel() == null ? "unknown" : chunk.embeddingModel();
        return ApiResponse.ok(ChunkVectorResponse.of(id, model, values), requestId(request));
    }

    @GetMapping("/{id}/similar")
    public ApiResponse<List<SimilarChunkResponse>> similar(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "5") int limit,
            @RequestParam(defaultValue = "false") boolean includeInvalid,
            HttpServletRequest request) {
        if (limit < 1 || limit > MAX_SIMILAR_LIMIT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, VALIDATION_MESSAGE,
                    List.of(new FieldError("limit", "limit 取值 1 到 " + MAX_SIMILAR_LIMIT)));
        }
        List<ChunkRepository.SimilarChunk> similar = queryService.similarOf(id, limit, includeInvalid);
        List<SimilarChunkResponse> responses = similar.stream()
                .map(SimilarChunkResponse::from)
                .toList();
        return ApiResponse.ok(responses, requestId(request));
    }

    private static String requestId(HttpServletRequest request) {
        return String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
    }
}
