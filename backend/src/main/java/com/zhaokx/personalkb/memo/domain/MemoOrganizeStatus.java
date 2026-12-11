package com.zhaokx.personalkb.memo.domain;

/**
 * 17.8.3 整理建议这一步的状态：NONE（还没有）、PENDING（排队或进行中）、
 * SUCCEEDED（至少一项建议）、NO_SUGGESTION（三项校验后都不剩）、FAILED（调用/解析失败）。
 * 与每项建议自己的 PENDING/ADOPTED/IGNORED 是两个层级。
 */
public enum MemoOrganizeStatus {
    NONE,
    PENDING,
    SUCCEEDED,
    NO_SUGGESTION,
    FAILED
}
