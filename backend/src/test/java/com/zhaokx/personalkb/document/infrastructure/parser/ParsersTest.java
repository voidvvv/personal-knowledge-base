package com.zhaokx.personalkb.document.infrastructure.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.domain.BlockType;
import com.zhaokx.personalkb.document.domain.DocumentFileType;
import com.zhaokx.personalkb.document.domain.DocumentParsingException;
import com.zhaokx.personalkb.document.domain.ParsedDocument;
import com.zhaokx.personalkb.document.support.SampleFiles;
import org.junit.jupiter.api.Test;

/**
 * 12.5.1 五个解析器：每种格式一个样例，断言标题与块结构；
 * 加密的 PDF、没有文本的 PDF、GBK 与 BOM 的 txt、xls 与 csv。
 */
class ParsersTest {

    private final TypedDocumentParserRegistry registry = new TypedDocumentParserRegistry();

    private ParsedDocument parse(DocumentFileType type, byte[] content) {
        return registry.parse(type, content);
    }

    @Test
    void txt_parsesParagraphsByBlankLine() {
        var parsed = parse(DocumentFileType.TXT, SampleFiles.txt());
        assertThat(parsed.blocks()).isNotEmpty();
        assertThat(parsed.blocks()).allMatch(block -> block.type() == BlockType.PARAGRAPH);
        String joined = parsed.blocks().get(0).text();
        assertThat(joined).contains("个人知识库使用指南");
    }

    @Test
    void txt_decodesGbkAndBom() {
        var gbk = parse(DocumentFileType.TXT, SampleFiles.txtGbk());
        assertThat(gbk.blocks()).anyMatch(block -> block.text().contains("上传文档后系统会自动解析"));
        var bom = parse(DocumentFileType.TXT, SampleFiles.txtWithBom());
        assertThat(bom.blocks()).anyMatch(block -> block.text().contains("个人知识库使用指南"));
    }

    @Test
    void md_recognizesHeadingsTablesAndCodeFence() {
        var parsed = parse(DocumentFileType.MD, SampleFiles.md());
        assertThat(parsed.title()).isEqualTo("员工手册");
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.HEADING && block.headingLevel() == 1);
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.HEADING && block.headingLevel() == 2);
        assertThat(parsed.blocks()).anyMatch(block -> block.type() == BlockType.TABLE_ROW);
        assertThat(parsed.blocks()).anyMatch(block -> block.type() == BlockType.CODE_BLOCK);
        // 表格分隔行不应成为内容
        assertThat(parsed.blocks()).noneMatch(block -> block.text().contains("---"));
    }

    @Test
    void pdf_extractsPerPageWithPageHeadings() {
        var parsed = parse(DocumentFileType.PDF, SampleFiles.pdf(3));
        long pageHeadings = parsed.blocks().stream()
                .filter(block -> block.type() == BlockType.HEADING)
                .filter(block -> block.text().matches("第 \\d+ 页"))
                .count();
        assertThat(pageHeadings).isEqualTo(3);
        assertThat(parsed.blocks()).anyMatch(block -> block.text().contains("Page 2"));
    }

    @Test
    void pdf_encryptedFailsWithReadableReason() {
        assertThatThrownBy(() -> parse(DocumentFileType.PDF, SampleFiles.encryptedPdf()))
                .isInstanceOfSatisfying(DocumentParsingException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.PARSE_ENCRYPTED_OR_CORRUPT);
                    assertThat(ex.getMessage()).contains("加密");
                });
    }

    @Test
    void pdf_scannedHasNoText() {
        var parsed = parse(DocumentFileType.PDF, SampleFiles.scannedPdf());
        // 无文字层：解析出 0 个内容块 → 上层按 PARSE_NO_TEXT 处理
        assertThat(parsed.blocks()).isEmpty();
    }

    @Test
    void docx_recognizesHeadingParagraphAndTable() {
        var parsed = parse(DocumentFileType.DOCX, SampleFiles.docx());
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.HEADING && block.text().contains("入职指南"));
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.PARAGRAPH && block.text().contains("人事部报到"));
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.TABLE_ROW && block.text().contains("签合同"));
    }

    @Test
    void xlsx_parsesTwoSheetsWithHeaderAndDataRows() {
        var parsed = parse(DocumentFileType.XLSX, SampleFiles.xlsx());
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.HEADING && block.text().contains("季度数据"));
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.HEADING && block.text().contains("客户名单"));
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.TABLE_ROW && block.text().contains("Q1"));
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.TABLE_ROW && block.text().contains("甲公司"));
    }

    @Test
    void xls_parsesLegacyWorkbook() {
        var parsed = parse(DocumentFileType.XLS, SampleFiles.xls());
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.HEADING && block.text().contains("库存表"));
        assertThat(parsed.blocks()).anyMatch(block ->
                block.type() == BlockType.TABLE_ROW && block.text().contains("键盘"));
    }

    @Test
    void csv_parsesHeaderAndRows() {
        var parsed = parse(DocumentFileType.CSV, SampleFiles.csv());
        assertThat(parsed.blocks()).anyMatch(block -> block.text().contains("张三"));
        assertThat(parsed.blocks()).anyMatch(block -> block.text().contains("北京"));
    }
}
