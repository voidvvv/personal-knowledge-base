package com.zhaokx.personalkb.chat.api;

import java.util.UUID;

/**
 * 7.7 创建会话请求体：categoryId 必填，title 可选（最长 100）。
 */
public record ChatSessionCreateRequest(UUID categoryId, String title) {
}
