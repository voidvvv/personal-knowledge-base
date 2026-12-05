package com.zhaokx.personalkb.document.infrastructure.parser;

import com.zhaokx.personalkb.document.domain.BlockType;
import com.zhaokx.personalkb.document.domain.DocumentParser;
import com.zhaokx.personalkb.document.domain.ParsedBlock;
import com.zhaokx.personalkb.document.domain.ParsedDocument;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 3.4 md 解析：保留原文；识别 # 标题（1-6 级）、围栏代码块、表格行、列表与段落。
 */
public class MarkdownParser implements DocumentParser {

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*\\S)\\s*$");
    private static final Pattern TABLE_ROW = Pattern.compile("^\\s*\\|.*\\|\\s*$");
    private static final Pattern TABLE_SEPARATOR = Pattern.compile("^\\s*\\|?(\\s*:?-+:?\\s*\\|)+\\s*:?-+:?\\s*\\|?\\s*$");
    private static final Pattern LIST_ITEM = Pattern.compile("^\\s*(?:[-*+]|\\d+[.)])\\s+");
    private static final Pattern FENCE = Pattern.compile("^\\s*(```|~~~)");
    /** B8：关闭围栏要求围栏独占一行（CommonMark：关闭围栏后只能有空白）；带信息串的围栏行（如 ```java）不关闭围栏。 */
    private static final Pattern FENCE_LINE_ONLY = Pattern.compile("^\\s*(```|~~~)\\s*$");

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        String text = TextDecoders.decode(content.readAllBytes());
        List<ParsedBlock> blocks = new ArrayList<>();
        boolean inCodeFence = false;
        for (String line : text.split("\\R", -1)) {
            // B8：lookingAt 只认行首围栏标记，行内出现 ``` 的普通段落不切换围栏
            if (inCodeFence) {
                if (FENCE_LINE_ONLY.matcher(line).lookingAt()) {
                    inCodeFence = false;
                }
                blocks.add(new ParsedBlock(BlockType.CODE_BLOCK, line.strip(), 0));
                continue;
            }
            if (FENCE.matcher(line).lookingAt()) {
                inCodeFence = true;
                blocks.add(new ParsedBlock(BlockType.CODE_BLOCK, line.strip(), 0));
                continue;
            }
            if (line.isBlank()) {
                continue;
            }
            Matcher heading = HEADING.matcher(line);
            if (heading.matches()) {
                blocks.add(new ParsedBlock(BlockType.HEADING, heading.group(2).strip(), heading.group(1).length()));
                continue;
            }
            if (TABLE_ROW.matcher(line).matches()) {
                if (!TABLE_SEPARATOR.matcher(line).matches()) {
                    blocks.add(new ParsedBlock(BlockType.TABLE_ROW, line.strip(), 0));
                }
                continue;
            }
            blocks.add(new ParsedBlock(BlockType.PARAGRAPH, line.strip(), 0));
        }
        return new ParsedDocument(firstHeading(blocks), blocks);
    }

    private static String firstHeading(List<ParsedBlock> blocks) {
        return blocks.stream()
                .filter(block -> block.type() == BlockType.HEADING)
                .map(ParsedBlock::text)
                .findFirst()
                .orElse("");
    }
}
