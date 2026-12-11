package com.zhaokx.personalkb.memo.domain;

/**
 * 20.5 表 kb_memo_image.rec_state 的取值（17.9.3 的口径）。本批只停留在 PENDING，
 * 其余两个值留给里程碑六的识别流程（17.9）。
 */
public enum MemoImageRecState {
    PENDING,
    DONE,
    FAILED,
    DISABLED
}
