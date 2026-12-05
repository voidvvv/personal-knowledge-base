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
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

/**
 * 3.4 Excel 解析（POI WorkbookFactory，同时覆盖 xlsx 与 xls/HSSF）：
 * 每个 sheet 输出"二级标题 + 表头行 + 数据行"；单元格用 DataFormatter
 * 按显示值取字符串（避免日期变成数字）。
 */
public class ExcelParser implements DocumentParser {

    public static final int MAX_ROWS_PER_SHEET = 10000;
    private static final String CELL_SEPARATOR = " | ";

    private final DataFormatter formatter = new DataFormatter();

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        List<ParsedBlock> blocks = new ArrayList<>();
        try (Workbook workbook = WorkbookFactory.create(content)) {
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                appendSheet(blocks, workbook.getSheetAt(s));
            }
        } catch (EncryptedDocumentException ex) {
            throw new DocumentParsingException(ErrorCode.PARSE_ENCRYPTED_OR_CORRUPT, "文件已加密，无法解析", ex);
        } catch (IOException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // WorkbookFactory 对损坏文件以多种运行时异常失败，统一按损坏处理
            throw new DocumentParsingException(ErrorCode.PARSE_ENCRYPTED_OR_CORRUPT, "文件已损坏，无法解析", ex);
        }
        return new ParsedDocument("", blocks);
    }

    private void appendSheet(List<ParsedBlock> blocks, Sheet sheet) {
        blocks.add(new ParsedBlock(BlockType.HEADING, sheet.getSheetName(), 2));
        int appended = 0;
        for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum() && appended < MAX_ROWS_PER_SHEET; r++) {
            Row row = sheet.getRow(r);
            if (row == null) {
                continue;
            }
            String line = rowText(row);
            if (line.isEmpty()) {
                continue;
            }
            blocks.add(new ParsedBlock(BlockType.TABLE_ROW, line, 0));
            appended++;
        }
    }

    private String rowText(Row row) {
        StringBuilder line = new StringBuilder();
        short lastCell = row.getLastCellNum();
        for (int c = 0; c < lastCell; c++) {
            if (!line.isEmpty()) {
                line.append(CELL_SEPARATOR);
            }
            line.append(formatter.formatCellValue(row.getCell(c)).strip());
        }
        return line.toString().strip();
    }
}
