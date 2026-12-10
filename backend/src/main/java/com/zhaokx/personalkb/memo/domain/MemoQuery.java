package com.zhaokx.personalkb.memo.domain;

import com.zhaokx.personalkb.document.domain.DocumentStatus;
import java.util.UUID;

/**
 * 17.4.1 备忘列表的筛选条件（全部可选；null 表示不过滤）。
 * validity 按 17.3 现算；pendingSuggestion=true 时只列有待处理整理建议的备忘（17.8）。
 * includeArchived=false（默认）时不列归档条目（docs/05 §2.1）。
 */
public record MemoQuery(
        UUID categoryId,
        String contentPattern,
        MemoValidity validity,
        DocumentStatus processingStatus,
        boolean pendingSuggestion,
        boolean includeArchived) {
}
