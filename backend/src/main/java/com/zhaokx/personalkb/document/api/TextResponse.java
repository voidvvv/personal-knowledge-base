package com.zhaokx.personalkb.document.api;

/**
 * 7.5 GET /documents/{id}/text 的 data：解析出的全文。界面不展示，供排障与测试使用。
 */
public record TextResponse(String content) {
}
