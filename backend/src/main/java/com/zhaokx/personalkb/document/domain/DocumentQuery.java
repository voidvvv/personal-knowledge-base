package com.zhaokx.personalkb.document.domain;

import java.util.List;
import java.util.UUID;

/**
 * 7.5 文档列表的筛选条件（全部可选；null 表示不过滤）。
 */
public record DocumentQuery(
        UUID categoryId,
        SourceType sourceType,
        DocumentStatus status,
        String titlePattern,
        List<UUID> ids) {
    public DocumentQuery {
        ids = ids == null ? List.of() : List.copyOf(ids);
    }
}
