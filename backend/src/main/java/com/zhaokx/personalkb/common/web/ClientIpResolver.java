package com.zhaokx.personalkb.common.web;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 客户端 IP：取远程地址。反代部署按 docs/03 §8 配置 server.forward-headers-strategy=framework：
 * Spring 的 ForwardedHeaderTransformer 用 X-Forwarded-For/Forwarded 改写 remoteAddr，
 * 限流按真实客户端分桶。信任前提（docs/04 第十五章）：backend 只经 compose 内网由
 * cloudflared/Nginx 到达，转发头只来自可信代理；直连可达时客户端可伪造转发头换桶。
 */
public final class ClientIpResolver {

    private ClientIpResolver() {
    }

    public static String resolve(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}
