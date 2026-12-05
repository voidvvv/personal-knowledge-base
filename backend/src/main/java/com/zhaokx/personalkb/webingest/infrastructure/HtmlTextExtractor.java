package com.zhaokx.personalkb.webingest.infrastructure;

import com.zhaokx.personalkb.document.domain.BlockType;
import com.zhaokx.personalkb.document.domain.ParsedBlock;
import com.zhaokx.personalkb.document.domain.ParsedDocument;
import com.zhaokx.personalkb.webingest.domain.ExtractedWebPage;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

/**
 * 8.2 正文抽取（jsoup）：删噪音节点 → article → main → body 容器优先级 →
 * h1-h6/p/li/tr/pre 输出为独立块（祖先已入选的元素跳过，避免嵌套重复计数）→
 * 折叠空白。标题取 title → 第一个 h1 → 主机名兜底，最长 255；正文上限 50 万字符。
 */
@Component
public class HtmlTextExtractor {

    public static final int MIN_TEXT_CHARS = 20;
    public static final int MAX_TITLE_CHARS = 255;
    public static final int MAX_BODY_CHARS = 500_000;

    private static final String NOISE = "script,style,noscript,template,svg,iframe,nav,header,footer,aside,form";
    private static final String CONTENT_SELECTOR = "h1,h2,h3,h4,h5,h6,p,li,tr,pre";
    private static final String TABLE_CELL_SEPARATOR = " | ";

    /** 抽取标题与正文块。fallbackTitle 为主机名（标题三级兜底的最后一级）。 */
    public ExtractedWebPage extract(byte[] htmlBytes, String fallbackTitle) {
        Document doc = parseSafely(htmlBytes);
        doc.select(NOISE).remove();
        Element container = contentContainer(doc);
        List<ParsedBlock> blocks = collectBlocks(container);
        String title = titleOf(doc, container, fallbackTitle);
        String fullText = String.join("\n", blocks.stream().map(ParsedBlock::text).toList());
        if (fullText.length() > MAX_BODY_CHARS) {
            fullText = fullText.substring(0, MAX_BODY_CHARS);
        }
        return new ExtractedWebPage(new ParsedDocument(title, blocks), fullText);
    }

    /** jsoup 的流式 parse 声明 IOException；字节已在手，解析失败按"目标返回了不可用内容"处理。 */
    private static Document parseSafely(byte[] htmlBytes) {
        try {
            return Jsoup.parse(new ByteArrayInputStream(htmlBytes), null, "");
        } catch (java.io.IOException ex) {
            throw new com.zhaokx.personalkb.webingest.domain.PageFetchException(
                    com.zhaokx.personalkb.common.api.ErrorCode.WEB_FETCH_FAILED, "页面内容无法解析", ex);
        }
    }

    private static Element contentContainer(Document doc) {
        Element article = doc.selectFirst("article");
        if (article != null) {
            return article;
        }
        Element main = doc.selectFirst("main");
        return main != null ? main : doc.body();
    }

    private static List<ParsedBlock> collectBlocks(Element container) {
        Set<Element> selected = new HashSet<>(container.select(CONTENT_SELECTOR));
        List<ParsedBlock> blocks = new ArrayList<>();
        for (Element el : container.select(CONTENT_SELECTOR)) {
            if (hasSelectedAncestor(el, selected)) {
                continue;
            }
            ParsedBlock block = toBlock(el);
            if (block != null && !block.text().isEmpty()) {
                blocks.add(block);
            }
        }
        return List.copyOf(blocks);
    }

    private static boolean hasSelectedAncestor(Element el, Set<Element> selected) {
        for (Element parent : el.parents()) {
            if (selected.contains(parent)) {
                return true;
            }
        }
        return false;
    }

    private static ParsedBlock toBlock(Element el) {
        String tag = el.tagName().toLowerCase(java.util.Locale.ROOT);
        return switch (tag) {
            case "h1" -> heading(el, 1);
            case "h2" -> heading(el, 2);
            case "h3" -> heading(el, 3);
            case "h4" -> heading(el, 4);
            case "h5" -> heading(el, 5);
            case "h6" -> heading(el, 6);
            case "tr" -> tableRow(el);
            case "pre" -> new ParsedBlock(BlockType.CODE_BLOCK, el.text(), 0);
            default -> new ParsedBlock(BlockType.PARAGRAPH, el.text(), 0);
        };
    }

    private static ParsedBlock heading(Element el, int level) {
        return new ParsedBlock(BlockType.HEADING, el.text(), level);
    }

    /** 表格行：单元格按显示文本用 " | " 连接（与 docx 解析器的口径一致）。 */
    private static ParsedBlock tableRow(Element el) {
        List<Element> cells = el.select("td,th");
        List<String> texts = new ArrayList<>();
        for (Element cell : cells) {
            texts.add(cell.text());
        }
        return new ParsedBlock(BlockType.TABLE_ROW, String.join(TABLE_CELL_SEPARATOR, texts), 0);
    }

    private static String titleOf(Document doc, Element container, String fallbackTitle) {
        String title = doc.title();
        if (title == null || title.isBlank()) {
            Element h1 = container.selectFirst("h1");
            title = h1 == null ? "" : h1.text();
        }
        if (title == null || title.isBlank()) {
            title = fallbackTitle == null ? "" : fallbackTitle;
        }
        title = title.strip();
        return title.length() > MAX_TITLE_CHARS ? title.substring(0, MAX_TITLE_CHARS) : title;
    }
}
