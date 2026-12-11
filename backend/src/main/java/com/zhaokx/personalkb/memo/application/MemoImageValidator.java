package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.MemoProperties;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.mime.MediaType;
import org.springframework.stereotype.Component;

/**
 * 20.5 上传校验（备忘图片，逐条）：空文件、单张大小（MEMO_IMAGE_MAX_BYTES）、
 * 类型（Tika 魔数探测照 8.1 第一步的现有做法，白名单 image/jpeg、image/png、image/webp，
 * 不信任客户端声明的类型）。不通过时抛 ApiException（提交时拒收，不建记录、不留半截文件）。
 */
@Component
public class MemoImageValidator {

    /** 20.5 白名单：类型 → 存储键扩展名（存储键由服务端生成，扩展名取自探测结果）。 */
    public static final Set<String> ALLOWED_MIME_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    private static final Map<String, String> EXTENSIONS_BY_MIME =
            Map.of("image/jpeg", "jpg", "image/png", "png", "image/webp", "webp");

    private final long maxBytes;
    private final org.apache.tika.detect.Detector detector = new org.apache.tika.detect.DefaultDetector();

    public MemoImageValidator(MemoProperties memoProperties) {
        this.maxBytes = memoProperties.imageMaxBytes();
    }

    /** 校验并返回探测结果；任何不通过都以对应错误码抛出（只看字节，不信任客户端声明）。 */
    public ValidatedImage validate(byte[] content) {
        if (content.length == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "空文件无法作为图片保存");
        }
        if (content.length > maxBytes) {
            throw new ApiException(ErrorCode.FILE_TOO_LARGE,
                    "单张图片超过 " + maxBytes + " 字节限制，请压缩后再传");
        }
        String detected = detectMimeType(content);
        if (detected == null || !ALLOWED_MIME_TYPES.contains(detected)) {
            throw new ApiException(ErrorCode.UNSUPPORTED_FILE_TYPE,
                    "不支持的图片类型" + (detected == null ? "" : "（探测到 " + detected + "）")
                            + "，目前支持 jpg、png、webp");
        }
        return new ValidatedImage(detected, EXTENSIONS_BY_MIME.get(detected), content.length);
    }

    /** 20.5：魔数探测照 8.1 第一步（Tika core），客户端声明的类型一律不信任。 */
    private String detectMimeType(byte[] content) {
        try {
            Metadata metadata = new Metadata();
            try (var stream = org.apache.tika.io.TikaInputStream.get(content)) {
                MediaType mediaType = detector.detect(stream, metadata, new org.apache.tika.parser.ParseContext());
                return mediaType == null ? null : mediaType.toString().toLowerCase(Locale.ROOT);
            }
        } catch (Exception ex) {
            // 探测器自身异常按类型不符处理（文件仍然会被拒收）
            return null;
        }
    }

    /** 校验通过后的探测结果：真实类型（入库 mime_type）、存储键扩展名、字节数。 */
    public record ValidatedImage(String mimeType, String extension, long byteSize) {
    }
}
