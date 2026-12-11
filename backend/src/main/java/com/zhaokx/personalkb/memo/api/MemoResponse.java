package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.memo.domain.MemoImageRecState;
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
 *
 * <p>17.9.3：imageRecognitionEnabled 是按条开关；imageRecognitionStatus 由各张图片推出
 * （NONE/DISABLED/PENDING/DONE/FAILED），列表与详情都用它。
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
        List<MemoImageResponse> images,
        boolean imageRecognitionEnabled,
        String imageRecognitionStatus) {

    public static MemoResponse from(MemoView view, Instant now, tools.jackson.databind.JsonNode suggestions,
            List<MemoImageResponse> images) {
        return from(view, now, suggestions, images, true);
    }

    /**
     * @param globalRecognitionEnabled 总开关 MEMO_IMAGE_RECOGNITION_ENABLED；关掉时备忘一级状态
     *        显示 DISABLED（不调用模型、图里的文字不参与新的识别），按条开关字段仍如实返回。
     */
    public static MemoResponse from(MemoView view, Instant now, tools.jackson.databind.JsonNode suggestions,
            List<MemoImageResponse> images, boolean globalRecognitionEnabled) {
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
                List.copyOf(images),
                view.imageRecognitionEnabled(),
                imageRecognitionStatus(view.imageRecognitionEnabled() && globalRecognitionEnabled,
                        images));
    }

    /**
     * 17.9.3 备忘一级识别状态：没有图片是 NONE；开关关着是 DISABLED；
     * 还有待识别/识别中的是 PENDING；至少一张失败是 FAILED；否则 DONE。
     */
    static String imageRecognitionStatus(boolean enabled, List<MemoImageResponse> images) {
        if (images == null || images.isEmpty()) {
            return "NONE";
        }
        if (!enabled) {
            return "DISABLED";
        }
        boolean anyPending = images.stream().anyMatch(image ->
                MemoImageRecState.PENDING.name().equals(image.recState())
                        || MemoImageRecState.PROCESSING.name().equals(image.recState()));
        if (anyPending) {
            return "PENDING";
        }
        boolean anyFailed = images.stream().anyMatch(image ->
                MemoImageRecState.FAILED.name().equals(image.recState()));
        if (anyFailed) {
            return "FAILED";
        }
        boolean anyDone = images.stream().anyMatch(image ->
                MemoImageRecState.DONE.name().equals(image.recState()));
        return anyDone ? "DONE" : "DISABLED";
    }
}
