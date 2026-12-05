package com.zhaokx.personalkb.webingest.api;

import java.util.UUID;

/**
 * 7.6 提交请求体：url 必填（规范化后 <= 2048 字符），categoryId 必须存在。
 */
public record WebPageIngestRequest(String url, UUID categoryId) {
}
