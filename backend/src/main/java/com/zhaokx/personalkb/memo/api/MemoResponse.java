package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.memo.domain.MemoValidity;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 17.4 备忘对象（示意，以实现为准）：详情、保存和修改的响应，以及列表的每一项。
 * validity 按 17.3 的顺序现算，不存库；processingStatus 取文档表的状态；
 * recordedAt 取文档表的创建时间；suggestions 由控制器用 JsonMapper 解析 jsonb 文本；
 * images 见 20.5（列表、详情、保存和修改的响应里都带）。
 */
public record MemoResponse(
        UUID id,
        UUID categoryId,
        String categoryName,
        String content,
        Instant recordedAt,
        Instant updatedAt,
        int version,
        String kind,
        Instant validFrom,
        Instant validUntil,
        Instant occurredAt,
        UUID supersededBy,
        Instant supersededAt,
        String validity,
        String processingStatus,
        String errorCode,
        String errorMessage,
        long chunkCount,
        String organizeStatus,
        tools.jackson.databind.JsonNode suggestions,
        List<MemoImageResponse> images) {

    public static MemoResponse from(MemoView view, Instant now, tools.jackson.databind.JsonNode suggestions,
            List<MemoImageResponse> images) {
        String validity = MemoValidity.compute(view.isSuperseded(), view.validFrom(),
                view.validUntil(), now).name();
        return new MemoResponse(
                view.id(),
                view.categoryId(),
                view.categoryName(),
                view.content(),
                view.recordedAt(),
                view.updatedAt(),
                view.version(),
                view.kind() == null ? null : view.kind().name(),
                view.validFrom(),
                view.validUntil(),
                view.occurredAt(),
                view.supersededBy(),
                view.supersededAt(),
                validity,
                view.processingStatus() == null ? null : view.processingStatus().name(),
                view.errorCode(),
                view.errorMessage(),
                view.chunkCount(),
                view.organizeStatus() == null ? "NONE" : view.organizeStatus().name(),
                suggestions,
                List.copyOf(images));
    }
}
