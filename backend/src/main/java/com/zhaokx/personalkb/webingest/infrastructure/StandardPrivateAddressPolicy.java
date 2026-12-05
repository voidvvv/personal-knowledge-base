package com.zhaokx.personalkb.webingest.infrastructure;

import com.zhaokx.personalkb.webingest.domain.PrivateAddressPolicy;

import java.net.InetAddress;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 8.2 的地址段清单判定（OWASP 最低要求 + 补充保留段）。
 * 显式 CIDR 比对，不用 isSiteLocalAddress() 这类内置方法（8.2 已实测 JDK 25 认不出
 * 64:ff9b::/96、100.64.0.0/10、198.18.0.0/15、240.0.0.0/4 等段）。
 */
@Component
public class StandardPrivateAddressPolicy implements PrivateAddressPolicy {

    /** "网络字节 + 前缀长度"形式的地址段，IPv4/IPv6 统一按字节前缀比对。 */
    private record Cidr(byte[] network, int prefixBits) {

        boolean matches(InetAddress address) {
            byte[] bytes = address.getAddress();
            if (bytes.length != network.length) {
                return false;
            }
            int fullBytes = prefixBits / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (bytes[i] != network[i]) {
                    return false;
                }
            }
            int remainder = prefixBits % 8;
            if (remainder == 0) {
                return true;
            }
            int mask = 0xFF << (8 - remainder) & 0xFF;
            return (bytes[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }

    private static final List<Cidr> BLOCKED_RANGES = List.of(
            // IPv4（8.2 表）
            cidr("0.0.0.0/8"),
            cidr("10.0.0.0/8"),
            cidr("100.64.0.0/10"),
            cidr("127.0.0.0/8"),
            cidr("169.254.0.0/16"),
            cidr("172.16.0.0/12"),
            cidr("192.0.0.0/24"),
            cidr("192.0.2.0/24"),
            cidr("198.18.0.0/15"),
            cidr("198.51.100.0/24"),
            cidr("192.168.0.0/16"),
            cidr("203.0.113.0/24"),
            cidr("224.0.0.0/4"),
            cidr("240.0.0.0/4"),
            // IPv6（8.2 表）
            cidr("::/128"),
            cidr("::1/128"),
            cidr("fc00::/7"),
            cidr("fe80::/10"),
            cidr("ff00::/8"),
            cidr("2001:db8::/32"),
            cidr("64:ff9b::/96"),
            cidr("64:ff9b:1::/48"),
            // IPv4 映射的 IPv6 单独按"还原成 IPv4 再判断"处理（isIpv4Mapped 分支）
            cidr("::ffff:0:0/96"));

    private static final int IPV4_LENGTH = 4;

    @Override
    public boolean isBlocked(InetAddress address) {
        if (address == null) {
            return false;
        }
        byte[] bytes = address.getAddress();
        // IPv4 映射地址（::ffff:a.b.c.d）：还原成 IPv4 再按 IPv4 规则判断（8.2）
        if (bytes.length == 16 && isIpv4MappedBytes(bytes)) {
            return isBlocked(unmapIpv4(bytes));
        }
        for (Cidr range : BLOCKED_RANGES) {
            if (range.matches(address)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isIpv4MappedBytes(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return bytes[10] == (byte) 0xff && bytes[11] == (byte) 0xff;
    }

    private static InetAddress unmapIpv4(byte[] bytes) {
        try {
            return InetAddress.getByAddress(java.util.Arrays.copyOfRange(bytes, 12, 16));
        } catch (java.net.UnknownHostException ex) {
            throw new IllegalStateException("IPv4 映射地址还原失败", ex);
        }
    }

    /** 只接受数值形式（InetAddress.getByName 对名称会做 DNS 查询，这里只用于字面量）。 */
    private static Cidr cidr(String literal) {
        int slash = literal.indexOf('/');
        String addrPart = slash < 0 ? literal : literal.substring(0, slash);
        int prefix = slash < 0 ? 0 : Integer.parseInt(literal.substring(slash + 1));
        try {
            return new Cidr(java.net.InetAddress.getByName(addrPart).getAddress(), prefix);
        } catch (java.net.UnknownHostException ex) {
            throw new IllegalStateException("内置地址段字面量不合法: " + literal, ex);
        }
    }
}
