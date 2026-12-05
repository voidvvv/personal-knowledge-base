package com.zhaokx.personalkb.webingest.infrastructure;

import com.zhaokx.personalkb.webingest.domain.HostResolver;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.springframework.stereotype.Component;

/**
 * 系统默认解析器（8.2 校验型 DnsResolver 的底层来源）。
 */
@Component
public class SystemHostResolver implements HostResolver {

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        return InetAddress.getAllByName(host);
    }
}
