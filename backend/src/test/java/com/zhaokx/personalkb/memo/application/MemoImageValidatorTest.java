package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.memo.application.MemoImageValidator.ValidatedImage;
import org.junit.jupiter.api.Test;

/**
 * 20.5 上传校验（单元）：白名单三种类型按魔数探测通过；声明无关紧要（只看字节）；
 * 空文件、超过单张大小、非图片按对应错误码拒绝。
 */
class MemoImageValidatorTest {

    private static final byte[] JPEG_BYTES = {
        (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 0x4A, 0x46,
        0x49, 0x46, 0x00, 0x01
    };
    private static final byte[] PNG_BYTES = {
        (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
    };
    /** RIFF....WEBP（webp 的魔数头）。 */
    private static final byte[] WEBP_BYTES = {
        0x52, 0x49, 0x46, 0x46, 0x24, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42, 0x50,
        0x56, 0x50, 0x38, 0x20
    };

    private final MemoImageValidator validator = new MemoImageValidator(
            new MemoProperties(4000, 1000, 9, 1073741824, true, 3, 30));

    @Test
    void whitelistTypes_detectedByMagic_pass() {
        assertThat(validator.validate(JPEG_BYTES).mimeType()).isEqualTo("image/jpeg");
        assertThat(validator.validate(PNG_BYTES).mimeType()).isEqualTo("image/png");
        assertThat(validator.validate(WEBP_BYTES).mimeType()).isEqualTo("image/webp");
        ValidatedImage validated = validator.validate(JPEG_BYTES);
        assertThat(validated.extension()).isEqualTo("jpg");
        assertThat(validated.byteSize()).isEqualTo(JPEG_BYTES.length);
    }

    @Test
    void emptyContent_rejectedAsValidationFailed() {
        assertThatThrownBy(() -> validator.validate(new byte[0]))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("空文件")
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    void overMaxBytes_rejectedAsFileTooLarge() {
        byte[] oversized = new byte[1001];
        System.arraycopy(JPEG_BYTES, 0, oversized, 0, JPEG_BYTES.length);
        assertThatThrownBy(() -> validator.validate(oversized))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.FILE_TOO_LARGE);
    }

    @Test
    void nonImageMagic_rejectedAsUnsupportedFileType() {
        assertThatThrownBy(() -> validator.validate("纯文本".getBytes()))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.UNSUPPORTED_FILE_TYPE);
        // 声明是 GIF（白名单之外）也拒绝——白名单只有 jpeg/png/webp
        byte[] gif = {(byte) 0x47, 0x49, 0x46, 0x38, 0x39, 0x61};
        assertThatThrownBy(() -> validator.validate(gif))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.UNSUPPORTED_FILE_TYPE);
    }
}
