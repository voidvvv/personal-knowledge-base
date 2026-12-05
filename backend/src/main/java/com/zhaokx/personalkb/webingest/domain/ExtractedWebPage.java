package com.zhaokx.personalkb.webingest.domain;

import com.zhaokx.personalkb.document.domain.ParsedDocument;

/**
 * 8.2 正文抽取结果：统一中间结构（标题 + 块）与渲染全文（供"没有正文"判定与字数统计）。
 */
public record ExtractedWebPage(ParsedDocument parsed, String fullText) {
}
