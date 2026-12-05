package com.zhaokx.personalkb.document.domain;

/**
 * 6.3 文档处理状态机：PENDING ──认领──▶ PROCESSING ──成功──▶ READY；
 * 失败落 FAILED；手动重试 FAILED → PENDING；PROCESSING 超 10 分钟由巡检重置。
 */
public enum DocumentStatus {
    PENDING,
    PROCESSING,
    READY,
    FAILED
}
