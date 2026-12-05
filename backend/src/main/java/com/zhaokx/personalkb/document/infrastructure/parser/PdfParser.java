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
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

/**
 * 3.4 pdf 解析（PDFBox 3.0.8）：逐页 PDFTextStripper 提取，页码写入章节路径，上限 500 页。
 * 加密或损坏抛 PARSE_ENCRYPTED_OR_CORRUPT；超页数抛 PARSE_TOO_LARGE。
 */
public class PdfParser implements DocumentParser {

    public static final int MAX_PAGES = 500;
    private static final String PAGE_HEADING_PREFIX = "第 ";
    private static final String PAGE_HEADING_SUFFIX = " 页";

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        byte[] bytes = content.readAllBytes();
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) {
                throw new DocumentParsingException(ErrorCode.PARSE_ENCRYPTED_OR_CORRUPT, "文件已加密，无法解析");
            }
            int pageCount = document.getNumberOfPages();
            if (pageCount > MAX_PAGES) {
                throw new DocumentParsingException(ErrorCode.PARSE_TOO_LARGE,
                        "文档页数超过上限 " + MAX_PAGES + " 页");
            }
            List<ParsedBlock> blocks = new ArrayList<>();
            for (int page = 1; page <= pageCount; page++) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(document).strip();
                if (pageText.isEmpty()) {
                    continue;
                }
                blocks.add(new ParsedBlock(BlockType.HEADING,
                        PAGE_HEADING_PREFIX + page + PAGE_HEADING_SUFFIX, 1));
                for (String paragraph : pageText.split("\\R\\s*\\R+")) {
                    if (!paragraph.isBlank()) {
                        blocks.add(new ParsedBlock(BlockType.PARAGRAPH, paragraph.strip(), 0));
                    }
                }
            }
            return new ParsedDocument("", blocks);
        } catch (InvalidPasswordException ex) {
            throw new DocumentParsingException(ErrorCode.PARSE_ENCRYPTED_OR_CORRUPT, "文件已加密，无法解析", ex);
        } catch (IOException ex) {
            throw new DocumentParsingException(ErrorCode.PARSE_ENCRYPTED_OR_CORRUPT, "文件已损坏，无法解析", ex);
        }
    }
}
