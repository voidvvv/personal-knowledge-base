package com.zhaokx.personalkb.memo.api;

/**
 * 事实版本的写入入参（docs/05 §2.4）。validFrom 必填；confirm=false 时先落为候选，
 * 用户确认后才进入检索与当前值查询。
 */
public record MemoFactRequest(
        String subjectKey,
        String attributeKey,
        String valueType,
        String valueText,
        String validFrom,
        String validUntil,
        Integer evidenceStart,
        Integer evidenceEnd,
        String evidenceText,
        Boolean confirm) {
}
