package com.zhaokx.personalkb.common.web;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 客户端 IP：取远程地址。经反代部署时由 forward-headers 策略改写 request.remoteAddr，
 * 本期不单独解析 X-Forwarded-For，避免伪造头绕过限流。
 */
public final class ClientIpResolver {

    private ClientIpResolver() {
    }

    public static String resolve(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}
