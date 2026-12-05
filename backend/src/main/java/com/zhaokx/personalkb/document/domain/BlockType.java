package com.zhaokx.personalkb.document.domain;

/**
 * 3.4 解析中间结构的块类型：1-6 级标题、段落、表格行、代码块。
 * level 仅对 HEADING 有意义（1-6）。
 */
public enum BlockType {
    HEADING,
    PARAGRAPH,
    TABLE_ROW,
    CODE_BLOCK
}
