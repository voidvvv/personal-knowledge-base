package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.memo.domain.MemoImage;
import java.util.UUID;

/**
 * 20.5 备忘对象里的 images 数组项：图片编号、顺序、类型、字节数、识别状态、
 * 识别文字、是否改过、失败原因（17.9.3：界面据此显示「图片内容未识别」与重试入口）。
 * recState 在用户可见的 PENDING/DONE/FAILED/DISABLED 之外，识别中会短暂出现 PROCESSING。
 */
public record MemoImageResponse(
        UUID imageId,
        int seq,
        String mimeType,
        long byteSize,
        String recState,
        String recText,
        boolean recEdited,
        String recError) {

    public static MemoImageResponse from(MemoImage image) {
        return new MemoImageResponse(
                image.imageId(),
                image.seq(),
                image.mimeType(),
                image.byteSize(),
                image.recState().name(),
                image.recText(),
                image.recEdited(),
                image.recError());
    }
}
