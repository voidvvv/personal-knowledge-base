package com.zhaokx.personalkb.webingest.infrastructure;

import com.zhaokx.personalkb.webingest.domain.BlockedHostException;
import com.zhaokx.personalkb.webingest.domain.HostResolver;
import com.zhaokx.personalkb.webingest.domain.PrivateAddressPolicy;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.apache.hc.client5.http.DnsResolver;

/**
 * 8.2 校验型 DnsResolver：挂在 HttpClient 连接管理器上，建立连接时调用的就是它。
 * 解析结果逐个过地址段清单，任何一个不是公网地址就抛 UnknownHostException，
 * 连接建立不起来（防 DNS 重绑定）。
 */
public class ValidatingDnsResolver implements DnsResolver {

    private final HostResolver hostResolver;
    private final PrivateAddressPolicy addressPolicy;

    public ValidatingDnsResolver(HostResolver hostResolver, PrivateAddressPolicy addressPolicy) {
        this.hostResolver = hostResolver;
        this.addressPolicy = addressPolicy;
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        InetAddress[] addresses = hostResolver.resolve(host);
        for (InetAddress address : addresses) {
            if (addressPolicy.isBlocked(address)) {
                throw new BlockedHostException(host);
            }
        }
        return addresses;
    }

    @Override
    public String resolveCanonicalHostname(String host) throws UnknownHostException {
        return host;
    }
}
