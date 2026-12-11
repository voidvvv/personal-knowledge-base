package com.zhaokx.personalkb.memo.domain;

/**
 * 17.8.3 每一项建议自己的处理状态：待处理、已采纳、已忽略。
 * 每项只能处理一次；列表的「待整理」记号与详情操作看的是这个状态，不是备忘的 organizeStatus。
 */
public enum MemoSuggestionState {
    PENDING,
    ADOPTED,
    IGNORED;

    public static MemoSuggestionState fromWireValue(String raw, MemoSuggestionState fallback) {
        if (raw == null) {
            return fallback;
        }
        for (MemoSuggestionState state : values()) {
            if (state.name().equals(raw)) {
                return state;
            }
        }
        return fallback;
    }
}
