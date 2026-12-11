package com.zhaokx.personalkb.memo.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 17.8.3 存进 kb_memo.organize_suggestions 的一项建议（不可变）。
 * 三类共用一个 record：按 type 取对应字段，未用到的字段为空。
 *
 * <ul>
 *   <li>kind：value 是建议的类别；</li>
 *   <li>validity：validFrom（可空）、validUntil、evidence（期限所依据的原文）；</li>
 *   <li>supersede：targetMemoId、reason、targetPreview（目标正文前 30 字，目标删除时接口返回空）。</li>
 * </ul>
 *
 * state 在采纳/忽略后变 ADOPTED/IGNORED；生成只写 PENDING，不改备忘本身的任何字段。
 */
public record MemoSuggestion(
        MemoSuggestionType type,
        MemoSuggestionState state,
        MemoKind kind,
        Instant validFrom,
        Instant validUntil,
        String evidence,
        UUID targetMemoId,
        String reason,
        String targetPreview) {

    public static final int TARGET_PREVIEW_CHARS = 30;

    public static MemoSuggestion kind(MemoKind value) {
        return new MemoSuggestion(MemoSuggestionType.KIND, MemoSuggestionState.PENDING, value,
                null, null, null, null, null, null);
    }

    public static MemoSuggestion validity(Instant validFrom, Instant validUntil, String evidence) {
        return new MemoSuggestion(MemoSuggestionType.VALIDITY, MemoSuggestionState.PENDING, null,
                validFrom, validUntil, evidence, null, null, null);
    }

    public static MemoSuggestion supersede(UUID targetMemoId, String reason, String targetPreview) {
        return new MemoSuggestion(MemoSuggestionType.SUPERSEDE, MemoSuggestionState.PENDING, null,
                null, null, null, targetMemoId, reason, targetPreview);
    }

    public boolean isPending() {
        return state == MemoSuggestionState.PENDING;
    }

    /** 采纳/忽略只改这一项自己的状态，其余字段原样保留。 */
    public MemoSuggestion withState(MemoSuggestionState newState) {
        return new MemoSuggestion(type, newState, kind, validFrom, validUntil, evidence,
                targetMemoId, reason, targetPreview);
    }

    /** 响应装配时按当下数据刷新目标预览；目标已删时传 null（接口返回空）。 */
    public MemoSuggestion withTargetPreview(String preview) {
        return new MemoSuggestion(type, state, kind, validFrom, validUntil, evidence,
                targetMemoId, reason, preview);
    }

    /** 17.8.3：取代项带目标正文前 30 个字符。 */
    public static String previewOf(String content) {
        if (content == null || content.isEmpty()) {
            return "";
        }
        return content.length() <= TARGET_PREVIEW_CHARS ? content : content.substring(0, TARGET_PREVIEW_CHARS);
    }
}
