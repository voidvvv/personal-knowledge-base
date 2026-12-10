package com.zhaokx.personalkb.memo.domain;

/**
 * 备忘编辑的变更类型：纠正原文（CORRECTION）与追加业务版本（VERSION）。
 * VERSION 通过新增一条备忘表达，旧条保留可回看，不在原条上覆盖。
 */
public enum MemoChangeType {
    CORRECTION,
    VERSION
}
