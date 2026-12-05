package com.zhaokx.personalkb.document.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;

/**
 * 测试样例文件工厂：程序化生成六种格式（含 GBK、BOM、两页 PDF、双 sheet
 * xlsx、xls、扫描版 PDF、加密 PDF）的小体积样例，供解析器单测与入库集成测试使用。
 * 生成的样例不进仓库（体积与二进制卫生），测试结束后由 JVM 临时目录清理。
 */
public final class SampleFiles {

    public static final String TXT_CONTENT = """
            个人知识库使用指南

            本文档介绍个人知识库的日常使用方式。

            上传文档后系统会自动解析、切片并向量化，稍后即可在测试页提问。
            """;

    public static final String MD_CONTENT = """
            # 员工手册

            入职流程分为三步：签合同、开通账号、参加入职培训。

            ## 2.1 福利概览

            | 项目 | 内容 |
            | --- | --- |
            | 五险一金 | 按国家规定缴纳 |
            | 年假 | 每年 10 天 |

            ```bash
            echo "代码块示例"
            ```
            """;

    private SampleFiles() {
    }

    public static byte[] txt() {
        return TXT_CONTENT.getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] txtGbk() {
        return TXT_CONTENT.getBytes(Charset.forName("GB18030"));
    }

    public static byte[] txtWithBom() {
        byte[] body = TXT_CONTENT.getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[body.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(body, 0, withBom, 3, body.length);
        return withBom;
    }

    public static byte[] md() {
        return MD_CONTENT.getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] csv() {
        return """
                姓名,城市,部门
                张三,北京,研发
                李四,上海,产品
                """.getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] docx() {
        try (var document = new org.apache.poi.xwpf.usermodel.XWPFDocument();
                var out = new ByteArrayOutputStream()) {
            var heading = document.createParagraph();
            heading.setStyle("Heading1");
            heading.createRun().setText("入职指南");
            var paragraph = document.createParagraph();
            paragraph.createRun().setText("第一天先到人事部报到，领取工牌与电脑。");
            var table = document.createTable(2, 2);
            table.getRow(0).getCell(0).setText("事项");
            table.getRow(0).getCell(1).setText("地点");
            table.getRow(1).getCell(0).setText("签合同");
            table.getRow(1).getCell(1).setText("人事部");
            document.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public static byte[] xlsx() {
        try (var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
                var out = new ByteArrayOutputStream()) {
            var sheetA = workbook.createSheet("季度数据");
            fillSheet(sheetA, List.of(List.of("季度", "营收"), List.of("Q1", "120"), List.of("Q2", "150")));
            var sheetB = workbook.createSheet("客户名单");
            fillSheet(sheetB, List.of(List.of("客户", "等级"), List.of("甲公司", "A"), List.of("乙公司", "B")));
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public static byte[] xls() {
        try (var workbook = new org.apache.poi.hssf.usermodel.HSSFWorkbook();
                var out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("库存表");
            fillSheet(sheet, List.of(List.of("商品", "数量"), List.of("键盘", "42"), List.of("鼠标", "18")));
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** 两页以上的 PDF（默认 3 页）。 */
    public static byte[] pdf(int pages) {
        try (var document = new org.apache.pdfbox.pdmodel.PDDocument();
                var out = new ByteArrayOutputStream()) {
            var font = new org.apache.pdfbox.pdmodel.font.PDType1Font(
                    org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA);
            for (int page = 1; page <= pages; page++) {
                var pdfPage = new org.apache.pdfbox.pdmodel.PDPage(
                        org.apache.pdfbox.pdmodel.common.PDRectangle.A4);
                document.addPage(pdfPage);
                try (var content = new org.apache.pdfbox.pdmodel.PDPageContentStream(
                        document, pdfPage,
                        org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode.OVERWRITE, true, true)) {
                    content.beginText();
                    content.setFont(font, 12);
                    content.newLineAtOffset(50, 700);
                    content.showText("Page " + page + " of the sample knowledge base document.");
                    content.endText();
                }
            }
            document.save(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** 扫描版 PDF：只有图形、没有文字层。 */
    public static byte[] scannedPdf() {
        try (var document = new org.apache.pdfbox.pdmodel.PDDocument();
                var out = new ByteArrayOutputStream()) {
            var page = new org.apache.pdfbox.pdmodel.PDPage(org.apache.pdfbox.pdmodel.common.PDRectangle.A4);
            document.addPage(page);
            try (var content = new org.apache.pdfbox.pdmodel.PDPageContentStream(
                    document, page,
                    org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode.OVERWRITE, true, true)) {
                content.setNonStrokingColor(0.78f, 0.78f, 0.78f);
                content.addRect(50, 400, 400, 200);
                content.fill();
            }
            document.save(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** 用户密码加密的 PDF。 */
    public static byte[] encryptedPdf() {
        try (var document = new org.apache.pdfbox.pdmodel.PDDocument();
                var out = new ByteArrayOutputStream()) {
            var page = new org.apache.pdfbox.pdmodel.PDPage(org.apache.pdfbox.pdmodel.common.PDRectangle.A4);
            document.addPage(page);
            var protection = new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner-secret", "user-secret",
                    new org.apache.pdfbox.pdmodel.encryption.AccessPermission());
            protection.setEncryptionKeyLength(128);
            document.protect(protection);
            document.save(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void fillSheet(org.apache.poi.ss.usermodel.Sheet sheet, List<List<String>> rows) {
        for (int r = 0; r < rows.size(); r++) {
            Row row = sheet.createRow(r);
            List<String> cells = rows.get(r);
            for (int c = 0; c < cells.size(); c++) {
                row.createCell(c).setCellValue(cells.get(c));
            }
        }
    }
}
