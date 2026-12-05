package com.zhaokx.personalkb.document.domain;

/**
 * 切片草稿：章节路径与正文（不含向量与 ID，向量化之后落库）。
 * 参与向量化的文本是 headingPath + "\n" + content（3.5）。
 */
public record ChunkDraft(String headingPath, String content) {

    /** 向量化输入文本：章节路径拼接正文。 */
    public String vectorizeText() {
        if (headingPath == null || headingPath.isBlank()) {
            return content;
        }
        return headingPath + "\n" + content;
    }
}
