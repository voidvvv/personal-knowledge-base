package com.zhaokx.personalkb.document.domain;

/**
 * 3.4 解析中间结构的块：类型 + 文本 + 标题层级。
 */
public record ParsedBlock(BlockType type, String text, int headingLevel) {
    public ParsedBlock {
        text = text == null ? "" : text.strip();
    }
}
