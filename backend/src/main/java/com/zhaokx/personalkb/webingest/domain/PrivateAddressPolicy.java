package com.zhaokx.personalkb.webingest.domain;

import java.net.InetAddress;

/**
 * 8.2 SSRF 地址段清单的判定接口：判断一个已解析出的地址是否为内网/本机/保留地址。
 * 实现必须逐段显式比对（不能只用 isSiteLocalAddress() 等内置方法——8.2 已实测 JDK 25
 * 认不出 64:ff9b::/96、100.64.0.0/10、198.18.0.0/15、240.0.0.0/4 等段）。
 * 接口放在 domain：document 模块的入库 Worker 与 webingest 的抓取客户端都要用它，
 * 而 document 不允许依赖 webingest（4.2），所以谁也不依赖对方的具体实现。
 */
public interface PrivateAddressPolicy {

    /** 是否属于被拦截的地址段（8.2 的 IPv4/IPv6/IPv4 映射 IPv6 清单）。 */
    boolean isBlocked(InetAddress address);
}
