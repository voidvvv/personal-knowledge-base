package com.zhaokx.personalkb.memo.api;

import java.util.UUID;

/**
 * 17.4.1 保存的入参。字段规则在服务层校验（时间写法、正文、类别取值），
 * 这里只承载数据。时间字符串按 17.3 解析。
 */
public record MemoCreateRequest(
        String content,
        UUID categoryId,
        String validFrom,
        String validUntil,
        String occurredAt,
        String kind,
        /** 17.9.3 按条识别开关：缺省（null）按开处理。 */
        Boolean imageRecognitionEnabled) {
}
