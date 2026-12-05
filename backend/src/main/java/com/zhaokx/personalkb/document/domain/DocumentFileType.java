package com.zhaokx.personalkb.document.domain;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 上传支持格式（8.1 白名单）：扩展名、Tika 魔数探测出的同族 MIME、提示文案。
 * xls 为项目经理追加（用 POI HSSF 处理，做法同 xlsx）；csv 为 P1。
 * MIME 家族以 Tika 4.2.0 实际探测结果为准，由单元测试固化。
 */
public enum DocumentFileType {
    TXT("txt", Set.of("text/plain")),
    MD("md", Set.of("text/plain", "text/markdown", "text/x-web-markdown")),
    PDF("pdf", Set.of("application/pdf")),
    DOCX("docx", Set.of("application/vnd.openxmlformats-officedocument.wordprocessingml.document")),
    XLSX("xlsx", Set.of("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")),
    XLS("xls", Set.of("application/vnd.ms-excel", "application/x-tika-msoffice",
            "application/x-tika-ooxml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")),
    CSV("csv", Set.of("text/plain", "text/csv", "application/csv"));

    public static final String SUPPORTED_EXTENSIONS_MESSAGE = "txt、md、pdf、docx、xlsx、xls、csv";

    private final String extension;
    private final Set<String> acceptedMimeTypes;

    DocumentFileType(String extension, Set<String> acceptedMimeTypes) {
        this.extension = extension;
        this.acceptedMimeTypes = Set.copyOf(acceptedMimeTypes);
    }

    public String extension() {
        return extension;
    }

    /** 探测出的 MIME 是否与本扩展名属于同一格式族。 */
    public boolean accepts(String detectedMimeType) {
        return detectedMimeType != null && acceptedMimeTypes.contains(detectedMimeType.toLowerCase(Locale.ROOT));
    }

    public static Optional<DocumentFileType> fromExtension(String rawExtension) {
        if (rawExtension == null) {
            return Optional.empty();
        }
        var normalized = rawExtension.toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(type -> type.extension.equals(normalized)).findFirst();
    }
}
