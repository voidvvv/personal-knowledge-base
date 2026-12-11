package com.zhaokx.personalkb.memo.domain;

/** 事实值的类型（docs/05 §2.4）；首批场景是项目值班电话（PHONE）。 */
public enum MemoFactValueType {
    TEXT,
    PHONE,
    NUMBER,
    DATE,
    BOOLEAN
}
