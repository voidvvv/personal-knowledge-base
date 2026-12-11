package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.common.config.MemoVisionProperties;
import com.zhaokx.personalkb.memo.application.MemoImageService;
import com.zhaokx.personalkb.memo.application.MemoSuggestionCodec;
import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoSuggestion;
import com.zhaokx.personalkb.memo.domain.MemoSuggestionType;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 备忘对象装配的公共一处（20.5：列表、详情、保存和修改的响应里都带 images）。
 * 保存/修改/图片接口与列表/详情共用，不写成两份。
 *
 * <p>17.8.3：suggestions 是 jsonb 数组；取代建议那一项另带目标正文前 30 个字符——
 * 响应装配时按当下数据取目标正文，目标已经删掉就带空。空/坏数据一律按空数组返回。
 */
@Component
public class MemoResponseAssembler {

    private final MemoImageService memoImageService;
    private final MemoOrganizeRepository organizeRepository;
    private final MemoVisionProperties visionProperties;

    public MemoResponseAssembler(MemoImageService memoImageService,
            MemoOrganizeRepository organizeRepository, MemoVisionProperties visionProperties) {
        this.memoImageService = memoImageService;
        this.organizeRepository = organizeRepository;
        this.visionProperties = visionProperties;
    }

    /** 单条：详情、保存、修改、追加图片、删除图片、采纳/忽略的响应。 */
    public MemoResponse toResponse(MemoView view) {
        List<MemoImage> images = memoImageService.imagesOf(view.id());
        List<MemoSuggestion> suggestions = MemoSuggestionCodec.deserialize(view.organizeSuggestions());
        Map<UUID, String> targetContents = targetContents(List.of(suggestions));
        return MemoResponse.from(view, Instant.now(), toJson(suggestions, targetContents),
                toImageResponses(images), visionProperties.enabled());
    }

    /** 列表：每一条都带 images（一次批量查出，避免逐条查询）；目标正文也一次批量取。 */
    public List<MemoResponse> toListResponses(List<MemoView> items) {
        if (items.isEmpty()) {
            return List.of();
        }
        Instant now = Instant.now();
        List<UUID> ids = items.stream().map(MemoView::id).toList();
        Map<UUID, List<MemoImage>> imagesByDoc = memoImageService.imagesOfDocuments(ids);
        Map<UUID, List<MemoSuggestion>> suggestionsByDoc = new HashMap<>();
        for (MemoView item : items) {
            suggestionsByDoc.put(item.id(),
                    MemoSuggestionCodec.deserialize(item.organizeSuggestions()));
        }
        Map<UUID, String> targetContents = targetContents(suggestionsByDoc.values().stream().toList());
        return items.stream()
                .map(item -> MemoResponse.from(item, now,
                        toJson(suggestionsByDoc.get(item.id()), targetContents),
                        toImageResponses(imagesByDoc.getOrDefault(item.id(), List.of())),
                        visionProperties.enabled()))
                .toList();
    }

    private List<MemoImageResponse> toImageResponses(List<MemoImage> images) {
        return images.stream().map(MemoImageResponse::from).toList();
    }

    private Map<UUID, String> targetContents(List<List<MemoSuggestion>> suggestions) {
        Set<UUID> targetIds = new HashSet<>();
        for (List<MemoSuggestion> group : suggestions) {
            for (MemoSuggestion suggestion : group) {
                if (suggestion.type() == MemoSuggestionType.SUPERSEDE && suggestion.targetMemoId() != null) {
                    targetIds.add(suggestion.targetMemoId());
                }
            }
        }
        return organizeRepository.findContents(targetIds);
    }

    private JsonNode toJson(List<MemoSuggestion> suggestions, Map<UUID, String> targetContents) {
        List<MemoSuggestion> resolved = new ArrayList<>(suggestions.size());
        for (MemoSuggestion suggestion : suggestions) {
            if (suggestion.type() != MemoSuggestionType.SUPERSEDE || suggestion.targetMemoId() == null) {
                resolved.add(suggestion);
                continue;
            }
            // 目标已被删：接口带空；目标还在：按当下正文取前 30 字。
            resolved.add(suggestion.withTargetPreview(
                    MemoSuggestion.previewOf(targetContents.get(suggestion.targetMemoId()))));
        }
        return MemoSuggestionCodec.toJsonNode(resolved);
    }
}
