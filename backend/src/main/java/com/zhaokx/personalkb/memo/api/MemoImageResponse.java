package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.memo.domain.MemoImage;
import java.util.UUID;

/**
 * 20.5 备忘对象里的 images 数组项：图片编号、顺序、类型、字节数、识别状态、
 * 识别文字、是否改过（rec_error 不出接口，识别留给里程碑六）。
 */
public record MemoImageResponse(
        UUID imageId,
        int seq,
        String mimeType,
        long byteSize,
        String recState,
        String recText,
        boolean recEdited) {

    public static MemoImageResponse from(MemoImage image) {
        return new MemoImageResponse(
                image.imageId(),
                image.seq(),
                image.mimeType(),
                image.byteSize(),
                image.recState().name(),
                image.recText(),
                image.recEdited());
    }
}
