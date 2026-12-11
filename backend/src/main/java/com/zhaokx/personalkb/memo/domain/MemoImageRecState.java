package com.zhaokx.personalkb.memo.domain;

/**
 * 20.5 表 kb_memo_image.rec_state 的取值（17.9.3 的口径）。
 *
 * <p>用户可见的三态是「待识别（PENDING）」「已识别（DONE）」「失败（FAILED）」，
 * 另有「识别开关关着（DISABLED）」。{@link #PROCESSING} 是里程碑六排队认领后的
 * 在途状态：认领时写入，完成/失败/人工改文字/开关关闭时离开；界面把它显示成「识别中」。
 * 备忘一级的状态由各张图片推出（识别中合并为 PENDING），见 MemoResponse。
 */
public enum MemoImageRecState {
    PENDING,
    PROCESSING,
    DONE,
    FAILED,
    DISABLED
}
