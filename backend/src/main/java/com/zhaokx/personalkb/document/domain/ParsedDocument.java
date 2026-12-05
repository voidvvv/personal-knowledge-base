package com.zhaokx.personalkb.document.domain;

import java.util.List;

/**
 * 3.4 统一的解析中间结构：标题 + 块列表。
 */
public record ParsedDocument(String title, List<ParsedBlock> blocks) {
    public ParsedDocument {
        blocks = List.copyOf(blocks);
    }
}
