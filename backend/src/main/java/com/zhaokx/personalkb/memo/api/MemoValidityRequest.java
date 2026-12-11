package com.zhaokx.personalkb.memo.api;

/**
 * 17.4.2 设或清除有效期的入参：两条一起全量替换；不传或传空表示清除。
 */
public record MemoValidityRequest(
        String validFrom,
        String validUntil) {
}
