package com.zhaokx.personalkb.document.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.IngestProperties;
import com.zhaokx.personalkb.document.domain.DocumentFileType;
import java.util.Locale;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.mime.MediaType;

import org.springframework.stereotype.Component;

/**
 * 8.1 第一步的逐文件校验：空文件、大小上限、扩展名白名单、
 * Tika 魔数探测（带文件名提示）必须与扩展名属于同一格式族。
 * 不通过时抛 ApiException（提交时拒收该文件，不建立记录）。
 */
@Component
public class FileValidator {

    private static final int MAX_FILE_NAME_CHARS = 255;
    private static final long BYTES_PER_MB = 1024L * 1024L;

    private final IngestProperties ingestProperties;
    private final org.apache.tika.detect.Detector detector =
            new org.apache.tika.detect.DefaultDetector();

    public FileValidator(IngestProperties ingestProperties) {
        this.ingestProperties = ingestProperties;
    }

    /** 校验并返回规范化结果；任何不通过都以对应错误码抛出。 */
    public ValidatedFile validate(String originalFileName, byte[] content) {
        if (content.length == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "空文件无法处理");
        }
        long maxBytes = (long) ingestProperties.maxFileSizeMb() * BYTES_PER_MB;
        if (content.length > maxBytes) {
            throw new ApiException(ErrorCode.FILE_TOO_LARGE,
                    "文件超过 " + ingestProperties.maxFileSizeMb() + "MB 限制，请压缩后再传");
        }
        String sanitized = sanitizeFileName(originalFileName);
        String extension = extensionOf(sanitized);
        var fileType = DocumentFileType.fromExtension(extension)
                .orElseThrow(() -> new ApiException(ErrorCode.UNSUPPORTED_FILE_TYPE,
                        "不支持的文件类型：" + (extension.isEmpty() ? "（无扩展名）" : extension)
                                + "，目前支持 " + DocumentFileType.SUPPORTED_EXTENSIONS_MESSAGE));
        String detected = detectMimeType(sanitized, content);
        if (!fileType.accepts(detected)) {
            throw new ApiException(ErrorCode.UNSUPPORTED_FILE_TYPE,
                    "文件内容与扩展名不符（探测到 " + detected + "），无法解析");
        }
        return new ValidatedFile(sanitized, extension, detected, fileType);
    }

    /** 8.1：只取基名，去掉控制字符，最长 255 字符。 */
    public static String sanitizeFileName(String originalFileName) {
        String baseName = originalFileName == null ? "unnamed" : originalFileName;
        int lastSlash = Math.max(baseName.lastIndexOf('/'), baseName.lastIndexOf('\\'));
        if (lastSlash >= 0) {
            baseName = baseName.substring(lastSlash + 1);
        }
        StringBuilder cleaned = new StringBuilder();
        for (char c : baseName.toCharArray()) {
            if (!Character.isISOControl(c)) {
                cleaned.append(c);
            }
        }
        String result = cleaned.toString().strip();
        if (result.isEmpty()) {
            result = "unnamed";
        }
        if (result.length() > MAX_FILE_NAME_CHARS) {
            result = result.substring(0, MAX_FILE_NAME_CHARS);
        }
        return result;
    }

    public static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private String detectMimeType(String fileName, byte[] content) {
        try {
            Metadata metadata = new Metadata();
            metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, fileName);
            try (var stream = org.apache.tika.io.TikaInputStream.get(content)) {
                MediaType mediaType = detector.detect(stream, metadata, new org.apache.tika.parser.ParseContext());
                return mediaType == null ? null : mediaType.toString();
            }
        } catch (Exception ex) {
            // 探测器自身异常按类型不符处理（文件仍然会被拒收）
            return null;
        }
    }

    /** 校验通过后的规范化结果。 */
    public record ValidatedFile(
            String fileName,
            String extension,
            String detectedMimeType,
            DocumentFileType fileType) {
    }
}
