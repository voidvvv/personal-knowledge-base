package com.zhaokx.personalkb.document.domain;

import java.util.UUID;

/**
 * 17.10 第 20 行：强制删除知识库时待清理文档的引用（record，不可变）。
 * MEMO 文档的图片文件键由调用方经 MemoContentReader 另行收集（20.5）。
 */
public record CategoryDocumentKey(
        UUID id,
        SourceType sourceType,
        String storageKey) {
}
