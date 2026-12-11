package com.zhaokx.personalkb.memo.domain;

import java.util.Optional;

/**
 * 17.8.2/17.8.4 整理建议的三类：类别（kind）、期限（validity）、取代（supersede）。
 * 接口路径里的 {type} 用小写线名；库里建议项的 type 字段同这组小写值。
 */
public enum MemoSuggestionType {
    KIND("kind"),
    VALIDITY("validity"),
    SUPERSEDE("supersede");

    private final String wireValue;

    MemoSuggestionType(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    /** 接口与库里的字符串 → 类型；不认识的返回 empty（接口按 404 处理）。 */
    public static Optional<MemoSuggestionType> fromWireValue(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        for (MemoSuggestionType type : values()) {
            if (type.wireValue.equals(raw)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}
