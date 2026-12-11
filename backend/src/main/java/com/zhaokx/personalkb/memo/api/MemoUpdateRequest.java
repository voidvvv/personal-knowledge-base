package com.zhaokx.personalkb.memo.api;

/**
 * 17.4.1 修改的入参：全量替换，version 必填（服务层校验"没带版本号"返回 400）。
 * kind/validFrom/validUntil 传空表示清除。
 */
public record MemoUpdateRequest(
        Integer version,
        String content,
        String kind,
        String validFrom,
        String validUntil,
        String occurredAt,
        /** 17.9.3 按条识别开关：null 表示这次修改不动开关。 */
        Boolean imageRecognitionEnabled) {
}
