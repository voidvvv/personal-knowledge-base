package com.zhaokx.personalkb.document.infrastructure.parser;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.domain.DocumentParsingException;
import com.zhaokx.personalkb.document.domain.DocumentParser;
import com.zhaokx.personalkb.document.domain.DocumentFileType;
import com.zhaokx.personalkb.document.domain.ParsedDocument;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;

/**
 * 3.4 解析器注册表实现：按探测出的类型分发到对应解析器。
 * 新增格式只需要加一个解析器类和一条注册。
 */
public class TypedDocumentParserRegistry implements com.zhaokx.personalkb.document.domain.DocumentParserRegistry {

    private final Map<DocumentFileType, DocumentParser> parsers = new EnumMap<>(DocumentFileType.class);

    public TypedDocumentParserRegistry() {
        PlainTextParser plainText = new PlainTextParser();
        parsers.put(DocumentFileType.TXT, plainText);
        parsers.put(DocumentFileType.CSV, new CsvParser());
        parsers.put(DocumentFileType.MD, new MarkdownParser());
        parsers.put(DocumentFileType.PDF, new PdfParser());
        parsers.put(DocumentFileType.DOCX, new DocxParser());
        parsers.put(DocumentFileType.XLSX, new ExcelParser());
        parsers.put(DocumentFileType.XLS, new ExcelParser());
    }

    @Override
    public ParsedDocument parse(DocumentFileType type, byte[] content) {
        DocumentParser parser = parsers.get(type);
        if (parser == null) {
            throw new DocumentParsingException(ErrorCode.PARSE_UNSUPPORTED_FORMAT,
                    "暂不支持的文件类型: " + type.extension());
        }
        try {
            return parser.parse(new ByteArrayInputStream(content));
        } catch (IOException ex) {
            throw new DocumentParsingException(ErrorCode.PARSE_ENCRYPTED_OR_CORRUPT, "文件已损坏，无法解析", ex);
        }
    }
}
