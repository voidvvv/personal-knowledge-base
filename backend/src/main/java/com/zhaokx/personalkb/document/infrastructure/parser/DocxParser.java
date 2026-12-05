package com.zhaokx.personalkb.document.infrastructure.parser;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.domain.BlockType;
import com.zhaokx.personalkb.document.domain.DocumentParsingException;
import com.zhaokx.personalkb.document.domain.DocumentParser;
import com.zhaokx.personalkb.document.domain.ParsedBlock;
import com.zhaokx.personalkb.document.domain.ParsedDocument;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

/**
 * 3.4 docx 解析（POI XWPFDocument）：按正文顺序遍历段落与表格；
 * 样式为"标题 N / Heading N"的段落识别为标题；表格每行用 " | " 连接。
 */
public class DocxParser implements DocumentParser {

    private static final Pattern HEADING_STYLE = Pattern.compile("(?i)(?:heading|标题)\\s*(\\d)");
    private static final String TABLE_CELL_SEPARATOR = " | ";

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        List<ParsedBlock> blocks = new ArrayList<>();
        try (XWPFDocument document = new XWPFDocument(content)) {
            for (var element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    appendParagraph(blocks, paragraph);
                } else if (element instanceof XWPFTable table) {
                    appendTable(blocks, table);
                }
            }
        } catch (DocumentParsingException | IOException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // POI 对损坏文件的失败以各种运行时异常抛出，统一按损坏处理
            throw new DocumentParsingException(ErrorCode.PARSE_ENCRYPTED_OR_CORRUPT, "文件已损坏，无法解析", ex);
        }
        return new ParsedDocument(firstHeading(blocks), blocks);
    }

    private void appendParagraph(List<ParsedBlock> blocks, XWPFParagraph paragraph) {
        String text = paragraph.getText();
        if (text == null || text.isBlank()) {
            return;
        }
        int headingLevel = headingLevelOf(paragraph);
        if (headingLevel > 0) {
            blocks.add(new ParsedBlock(BlockType.HEADING, text.strip(), headingLevel));
        } else {
            blocks.add(new ParsedBlock(BlockType.PARAGRAPH, text.strip(), 0));
        }
    }

    private void appendTable(List<ParsedBlock> blocks, XWPFTable table) {
        for (XWPFTableRow row : table.getRows()) {
            List<String> cells = row.getTableCells().stream().map(XWPFTableCell::getText).toList();
            blocks.add(new ParsedBlock(BlockType.TABLE_ROW, String.join(TABLE_CELL_SEPARATOR, cells), 0));
        }
    }

    private int headingLevelOf(XWPFParagraph paragraph) {
        String styleId = paragraph.getStyle();
        if (styleId != null) {
            Matcher matcher = HEADING_STYLE.matcher(styleId);
            if (matcher.find()) {
                return clampLevel(Integer.parseInt(matcher.group(1)));
            }
        }
        var styles = paragraph.getDocument().getStyles();
        if (styles == null) {
            return 0;
        }
        var style = styles.getStyle(styleIdOrDefault(paragraph));
        if (style != null && style.getName() != null) {
            Matcher matcher = HEADING_STYLE.matcher(style.getName());
            if (matcher.find()) {
                return clampLevel(Integer.parseInt(matcher.group(1)));
            }
        }
        return 0;
    }

    private static String styleIdOrDefault(XWPFParagraph paragraph) {
        return paragraph.getStyle() == null ? "Normal" : paragraph.getStyle();
    }

    private static int clampLevel(int level) {
        return Math.clamp(level, 1, 6);
    }

    private static String firstHeading(List<ParsedBlock> blocks) {
        return blocks.stream()
                .filter(block -> block.type() == BlockType.HEADING)
                .map(ParsedBlock::text)
                .findFirst()
                .orElse("");
    }
}
