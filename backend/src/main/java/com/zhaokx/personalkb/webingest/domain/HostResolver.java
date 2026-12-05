package com.zhaokx.personalkb.webingest.domain;

import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * 域名解析接口（8.2）：解析域名的全部 A/AAAA 记录并逐个做地址段校验。
 * 抽出接口是为了两件事：生产走系统解析器；测试可以把测试域名指到本机夹具服务，
 * 从而在不依赖外网与不放宽 SSRF 清单的前提下做全链路集成测试。
 */
public interface HostResolver {

    InetAddress[] resolve(String host) throws UnknownHostException;
}
