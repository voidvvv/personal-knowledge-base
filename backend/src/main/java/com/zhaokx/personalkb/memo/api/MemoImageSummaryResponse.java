package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.memo.domain.MemoImage;
import java.util.UUID;

/**
 * 引用缩略图发现接口的最小元数据：只给图片编号、顺序、类型、字节数。
 * 不含存储键、不含识别文字、不含字节；调用方用 (memoId, imageId) 走既有
 * 最小权限缩略图接口读取。缺省兼容：老引用没有图片字段时按 memoId 懒加载这个列表。
 */
public record MemoImageSummaryResponse(
        UUID imageId,
        int seq,
        String mimeType,
        long byteSize) {

    public static MemoImageSummaryResponse from(MemoImage image) {
        return new MemoImageSummaryResponse(
                image.imageId(), image.seq(), image.mimeType(), image.byteSize());
    }
}
