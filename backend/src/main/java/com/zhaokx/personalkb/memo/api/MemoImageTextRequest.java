package com.zhaokx.personalkb.memo.api;

/**
 * 17.9.3 改一张图片的识别文字：入参只有这一张的新文字。
 * 空串表示清空（这张不再贡献检索文字），长度上限在服务层校验。
 */
public record MemoImageTextRequest(String text) {
}
