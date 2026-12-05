package com.zhaokx.personalkb.document.domain;

/**
 * 3.4 解析器注册表（领域接口，实现在 infrastructure）：
 * 按探测出的文件类型分发到对应解析器。
 */
public interface DocumentParserRegistry {

    ParsedDocument parse(DocumentFileType type, byte[] content);
}
