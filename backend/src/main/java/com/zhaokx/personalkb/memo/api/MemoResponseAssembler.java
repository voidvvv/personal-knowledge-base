package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.memo.application.MemoImageService;
import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 备忘对象装配的公共一处（20.5：列表、详情、保存和修改的响应里都带 images）。
 * 保存/修改/图片接口与列表/详情共用，不写成两份。
 */
@Component
public class MemoResponseAssembler {

    private final JsonMapper jsonMapper;
    private final MemoImageService memoImageService;

    public MemoResponseAssembler(JsonMapper jsonMapper, MemoImageService memoImageService) {
        this.jsonMapper = jsonMapper;
        this.memoImageService = memoImageService;
    }

    /** 单条：详情、保存、修改、追加图片、删除图片的响应。 */
    public MemoResponse toResponse(MemoView view) {
        List<MemoImage> images = memoImageService.imagesOf(view.id());
        return MemoResponse.from(view, Instant.now(), parseSuggestions(view.organizeSuggestions()),
                toImageResponses(images));
    }

    /** 列表：每一条都带 images（一次批量查出，避免逐条查询）。 */
    public List<MemoResponse> toListResponses(List<MemoView> items) {
        if (items.isEmpty()) {
            return List.of();
        }
        Instant now = Instant.now();
        List<UUID> ids = items.stream().map(MemoView::id).toList();
        Map<UUID, List<MemoImage>> imagesByDoc = memoImageService.imagesOfDocuments(ids);
        return items.stream()
                .map(item -> MemoResponse.from(item, now,
                        parseSuggestions(item.organizeSuggestions()),
                        toImageResponses(imagesByDoc.getOrDefault(item.id(), List.of()))))
                .toList();
    }

    private List<MemoImageResponse> toImageResponses(List<MemoImage> images) {
        return images.stream().map(MemoImageResponse::from).toList();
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
}
