package com.zhaokx.personalkb.document.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.common.api.ApiException;
import org.junit.jupiter.api.Test;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.IngestProperties;
import com.zhaokx.personalkb.document.domain.DocumentFileType;
import com.zhaokx.personalkb.document.support.SampleFiles;

/**
 * 8.1 逐文件校验（8.1 表格的每一行一条用例）。
 */
class FileValidatorTest {

    private final FileValidator validator = new FileValidator(new IngestProperties(20, 5, 2, 60000));

    @Test
    void validate_acceptsAllSupportedFormats() {
        // 以 Tika 4.2.0 实际探测结果为准：每个样例都必须通过同族校验
        assertThat(validator.validate("说明.txt", SampleFiles.txt()).fileType()).isEqualTo(DocumentFileType.TXT);
        assertThat(validator.validate("说明GBK.txt", SampleFiles.txtGbk()).fileType()).isEqualTo(DocumentFileType.TXT);
        assertThat(validator.validate("说明BOM.txt", SampleFiles.txtWithBom()).fileType())
                .isEqualTo(DocumentFileType.TXT);
        assertThat(validator.validate("手册.md", SampleFiles.md()).fileType()).isEqualTo(DocumentFileType.MD);
        assertThat(validator.validate("指南.pdf", SampleFiles.pdf(2)).fileType()).isEqualTo(DocumentFileType.PDF);
        assertThat(validator.validate("数据.xlsx", SampleFiles.xlsx()).fileType()).isEqualTo(DocumentFileType.XLSX);
        assertThat(validator.validate("旧表.xls", SampleFiles.xls()).fileType()).isEqualTo(DocumentFileType.XLS);
        assertThat(validator.validate("表.csv", SampleFiles.csv()).fileType()).isEqualTo(DocumentFileType.CSV);
    }

    @Test
    void validate_rejectsWrongMagicNumber() {
        // 改了扩展名：txt 内容伪装成 pdf 扩展名 → 魔数与扩展名不同族
        assertThatThrownBy(() -> validator.validate("伪装.pdf", SampleFiles.txt()))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UNSUPPORTED_FILE_TYPE));
    }

    @Test
    void validate_rejectsUnsupportedExtension() {
        assertThatThrownBy(() -> validator.validate("程序.exe", new byte[]{1, 2, 3}))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UNSUPPORTED_FILE_TYPE);
                    assertThat(ex.getMessage()).contains("txt、md、pdf、docx、xlsx、xls、csv");
                });
    }

    @Test
    void validate_rejectsEmptyFile() {
        assertThatThrownBy(() -> validator.validate("空.txt", new byte[0]))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void validate_rejectsOversizeFile() {
        var validator = new FileValidator(new IngestProperties(1, 5, 2, 60000));
        byte[] big = new byte[1024 * 1024 + 1];
        assertThatThrownBy(() -> validator.validate("大.txt", big))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FILE_TOO_LARGE));
    }

    @Test
    void sanitizeFileName_stripsPathAndControlChars() {
        assertThat(FileValidator.sanitizeFileName("../evil\\path/报告.txt")).isEqualTo("报告.txt");
        assertThat(FileValidator.sanitizeFileName("a\u0000b.txt")).isEqualTo("ab.txt");
        assertThat(FileValidator.sanitizeFileName("x".repeat(300) + ".pdf").length()).isEqualTo(255);
        assertThat(FileValidator.sanitizeFileName("")).isEqualTo("unnamed");
    }

    @Test
    void extensionOf_handlesEdgeCases() {
        assertThat(FileValidator.extensionOf("a.txt")).isEqualTo("txt");
        assertThat(FileValidator.extensionOf("A.TXT")).isEqualTo("txt");
        assertThat(FileValidator.extensionOf("noext")).isEmpty();
        assertThat(FileValidator.extensionOf("dotfile.")).isEmpty();
    }
}
