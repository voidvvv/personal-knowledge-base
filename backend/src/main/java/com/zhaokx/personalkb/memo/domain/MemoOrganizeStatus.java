package com.zhaokx.personalkb.memo.domain;

/**
 * 17.8.3 整理建议这一步的状态。本批只存取（恒为 NONE），编排逻辑归后面的批次。
 */
public enum MemoOrganizeStatus {
    NONE,
    PENDING,
    SUCCEEDED,
    NO_SUGGESTION,
    FAILED
}
