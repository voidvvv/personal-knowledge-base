package com.zhaokx.personalkb.memo.domain;

/** 事实版本的确认状态（docs/05 §2.4）：候选不生效，确认后才进入检索与历史查询。 */
public enum MemoFactStatus {
    CANDIDATE,
    CONFIRMED,
    RETRACTED
}
