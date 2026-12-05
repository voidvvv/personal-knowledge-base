package com.zhaokx.personalkb.document.domain;

import java.io.IOException;
import java.io.InputStream;

/**
 * 3.4 解析器接口：输入原始字节流，输出统一的 ParsedDocument。
 * 实现在 infrastructure（POI/PDFBox/Tika 依赖只出现在那里）。
 * 解析失败抛 DocumentParsingException（携带 7.3 的文档级错误码）。
 */
public interface DocumentParser {

    ParsedDocument parse(InputStream content) throws IOException;
}
