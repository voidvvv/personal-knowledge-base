package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoSuggestion;
import com.zhaokx.personalkb.memo.domain.MemoSuggestionState;
import com.zhaokx.personalkb.memo.domain.MemoSuggestionType;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 17.8.4 采纳与忽略。复用现有的写侧语义：
 * <ul>
 *   <li>采纳类别 → {@link MemoService#updateKind}（只改标签，不重向量化）；</li>
 *   <li>采纳期限 → {@link MemoService#updateValidity}（立即覆盖 published 元数据，不重向量化）；</li>
 *   <li>采纳取代 → {@link MemoService#supersede}（目标旧备忘被当前备忘取代，方向不能反）；</li>
 *   <li>忽略 → 只把该项 state 改 IGNORED，备忘本身不变。</li>
 * </ul>
 *
 * <p>每项只能处理一次：在知识库锁内按当下数据复查，state 不是 PENDING 时 409
 * MEMO_SUGGESTION_CONFLICT；建议不存在或 type 不合法 404。采纳取代前按 17.8.4 的四步
 * 当前状态核对，不信任生成建议那一刻的判断。任何一步失败整事务回滚，建议保持 PENDING。
 */
@Service
public class MemoSuggestionService {

    private static final Logger log = LoggerFactory.getLogger(MemoSuggestionService.class);

    private final MemoRepository memoRepository;
    private final MemoOrganizeRepository organizeRepository;
    private final MemoService memoService;

    public MemoSuggestionService(MemoRepository memoRepository, MemoOrganizeRepository organizeRepository,
            MemoService memoService) {
        this.memoRepository = memoRepository;
        this.organizeRepository = organizeRepository;
        this.memoService = memoService;
    }

    /** 17.8.4 采纳：返回更新后的备忘对象（建议数组里该项变 ADOPTED）。 */
    @Transactional
    public MemoView adopt(UUID memoId, String rawType) {
        MemoSuggestionType type = requireType(rawType);
        MemoView current = requireView(memoId);
        memoRepository.lockScope(current.categoryId());
        current = requireView(memoId);
        List<MemoSuggestion> suggestions = MemoSuggestionCodec.deserialize(current.organizeSuggestions());
        int index = locate(suggestions, type);
        if (index < 0) {
            throw missingSuggestion(suggestions, type);
        }
        MemoSuggestion item = suggestions.get(index);
        applyAdoption(memoId, type, item);
        List<MemoSuggestion> updated = new ArrayList<>(suggestions);
        updated.set(index, item.withState(MemoSuggestionState.ADOPTED));
        organizeRepository.updateSuggestions(memoId, MemoSuggestionCodec.serialize(updated), Instant.now());
        return requireView(memoId);
    }

    /** 17.8.4 忽略：只标该项 state，备忘本身不变；返回更新后的备忘对象。 */
    @Transactional
    public MemoView ignore(UUID memoId, String rawType) {
        MemoSuggestionType type = requireType(rawType);
        MemoView current = requireView(memoId);
        memoRepository.lockScope(current.categoryId());
        current = requireView(memoId);
        List<MemoSuggestion> suggestions = MemoSuggestionCodec.deserialize(current.organizeSuggestions());
        int index = locate(suggestions, type);
        if (index < 0) {
            throw missingSuggestion(suggestions, type);
        }
        MemoSuggestion item = suggestions.get(index);
        List<MemoSuggestion> updated = new ArrayList<>(suggestions);
        updated.set(index, item.withState(MemoSuggestionState.IGNORED));
        organizeRepository.updateSuggestions(memoId, MemoSuggestionCodec.serialize(updated), Instant.now());
        return requireView(memoId);
    }

    /** --- 采纳的具体语义 --- */

    private void applyAdoption(UUID currentMemoId, MemoSuggestionType type, MemoSuggestion item) {
        switch (type) {
            case KIND -> {
                if (item.kind() == null) {
                    throw unusableSuggestion();
                }
                memoService.updateKind(currentMemoId, item.kind());
            }
            case VALIDITY -> {
                if (item.validUntil() == null) {
                    throw unusableSuggestion();
                }
                memoService.updateValidity(currentMemoId, item.validFrom(), item.validUntil());
            }
            case SUPERSEDE -> adoptSupersede(currentMemoId, item);
            default -> throw new IllegalStateException("未知建议类型: " + type);
        }
    }

    /**
     * 17.8.4 采纳取代的四步核对：目标仍存在且是备忘、不是自己、没有被别的备忘取代；
     * 通过后调现有 supersede（target 旧、current 新）。核对不过时抛 409，事务回滚，
     * 这一项保持 PENDING，老板可以改选忽略。
     */
    private void adoptSupersede(UUID currentMemoId, MemoSuggestion item) {
        UUID targetId = item.targetMemoId();
        if (targetId == null) {
            throw unusableSuggestion();
        }
        if (targetId.equals(currentMemoId)) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT, "建议取代的目标不能是这条备忘自己");
        }
        MemoView target = memoRepository.findViewByDocumentId(targetId).orElse(null);
        if (target == null) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT, "那条备忘已经被删除，不能采纳这次取代");
        }
        if (target.isSuperseded()) {
            throw new ApiException(ErrorCode.MEMO_SUPERSEDE_CONFLICT, "那条备忘已经被另一条取代，不能采纳这次取代");
        }
        // 现有 supersede 会再复查同库、目标（=当前这条）可检索、不形成循环；失败 409。
        memoService.supersede(targetId, currentMemoId);
    }

    /** --- 公共 --- */

    private static MemoSuggestionType requireType(String rawType) {
        return MemoSuggestionType.fromWireValue(rawType)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "整理建议类型不存在"));
    }

    private MemoView requireView(UUID memoId) {
        return memoRepository.findViewByDocumentId(memoId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "备忘不存在"));
    }

    /** 待处理的这一项下标；没有返回 -1。 */
    private static int locate(List<MemoSuggestion> suggestions, MemoSuggestionType type) {
        for (int i = 0; i < suggestions.size(); i++) {
            MemoSuggestion candidate = suggestions.get(i);
            if (candidate.type() == type && candidate.isPending()) {
                return i;
            }
        }
        return -1;
    }

    /** 有这一类建议但已经处理过 → 409；根本没有这一类 → 404。 */
    private static ApiException missingSuggestion(List<MemoSuggestion> suggestions, MemoSuggestionType type) {
        boolean exists = suggestions.stream().anyMatch(suggestion -> suggestion.type() == type);
        if (exists) {
            return new ApiException(ErrorCode.MEMO_SUGGESTION_CONFLICT, "这项建议已经采纳或忽略过");
        }
        return new ApiException(ErrorCode.NOT_FOUND, "这条备忘没有这一类整理建议");
    }

    private static ApiException unusableSuggestion() {
        log.debug("整理建议数据缺少可执行字段，按不存在处理");
        return new ApiException(ErrorCode.NOT_FOUND, "这条备忘的整理建议不可用");
    }
}
