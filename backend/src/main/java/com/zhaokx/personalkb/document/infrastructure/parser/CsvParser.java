package com.zhaokx.personalkb.document.infrastructure.parser;

import com.zhaokx.personalkb.document.domain.BlockType;
import com.zhaokx.personalkb.document.domain.DocumentParser;
import com.zhaokx.personalkb.document.domain.ParsedBlock;
import com.zhaokx.personalkb.document.domain.ParsedDocument;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 3.4 csv 解析（P1）：首行作为表头，每个数据行输出为表格行；编码处理与 txt 相同。
 * 行内单元格支持双引号包裹与转义（""）；不支持跨行单元格（记录在开发进度文档）。
 */
public class CsvParser implements DocumentParser {

    private static final char QUOTE = '"';
    private static final char COMMA = ',';

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        String text = TextDecoders.decode(content.readAllBytes());
        List<ParsedBlock> blocks = new ArrayList<>();
        List<List<String>> rows = parseRows(text);
        for (int i = 1; i < rows.size(); i++) {
            blocks.add(new ParsedBlock(BlockType.TABLE_ROW, String.join(" | ", rows.get(i)), 0));
        }
        return new ParsedDocument("", blocks);
    }

    private List<List<String>> parseRows(String text) {
        List<List<String>> rows = new ArrayList<>();
        for (String rawLine : text.split("\\R", -1)) {
            if (rawLine.isBlank()) {
                continue;
            }
            rows.add(parseLine(rawLine));
        }
        return rows;
    }

    private List<String> parseLine(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == QUOTE) {
                    boolean isEscapedQuote = i + 1 < line.length() && line.charAt(i + 1) == QUOTE;
                    if (isEscapedQuote) {
                        cell.append(QUOTE);
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == QUOTE) {
                inQuotes = true;
            } else if (c == COMMA) {
                cells.add(cell.toString().strip());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString().strip());
        return cells;
    }
}
