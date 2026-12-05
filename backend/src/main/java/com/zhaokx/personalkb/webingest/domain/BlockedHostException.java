package com.zhaokx.personalkb.webingest.domain;

import java.net.UnknownHostException;

/**
 * 解析结果命中内网/保留地址段时抛出（校验型 DnsResolver 与 URL 校验共用）。
 * 继承 UnknownHostException 以便沿 JDK/HttpClient 的解析异常通道传播，
 * 上层用它区分"解析失败"（WEB_FETCH_FAILED）与"被 SSRF 拦截"（WEB_URL_BLOCKED）。
 */
public class BlockedHostException extends UnknownHostException {

    public BlockedHostException(String host) {
        super("已拦截指向内网或保留地址的解析: " + host);
    }
}
