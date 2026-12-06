package com.zhaokx.personalkb.chat.api;

import java.util.List;
import java.util.UUID;

/**
 * 7.7/16.11 创建会话请求体：categoryIds 必填（1-10 个），title 可选（最长 100）。
 */
public record ChatSessionCreateRequest(List<UUID> categoryIds, String title) {
}
