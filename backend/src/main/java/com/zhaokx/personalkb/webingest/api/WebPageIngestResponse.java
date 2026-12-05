package com.zhaokx.personalkb.webingest.api;

/**
 * 7.6 响应 data。status 为文档当前状态（PENDING 或 FAILED；changed=false 时为既有文档状态）。
 */
public record WebPageIngestResponse(String documentId, String status, String errorCode,
        String errorMessage, String title, boolean changed) {
}
