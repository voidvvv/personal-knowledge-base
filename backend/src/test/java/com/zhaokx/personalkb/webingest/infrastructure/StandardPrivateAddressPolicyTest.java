package com.zhaokx.personalkb.webingest.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;

/**
 * 8.2 地址段清单（13.5 验收 2 的地址段判定基础）。
 * 全段显式比对：逐段边界值 + IPv4 映射还原 + NAT64 + JDK 内置方法认不出的段。
 */
class StandardPrivateAddressPolicyTest {

    private final StandardPrivateAddressPolicy policy = new StandardPrivateAddressPolicy();

    private boolean blocked(String literal) throws UnknownHostException {
        // 字面量形式（含十进制整数、127.1 等变形写法）由解析层还原成真实地址，这里直接判地址
        return policy.isBlocked(InetAddress.getByName(literal));
    }

    @Test
    void acceptanceList_allBlocked() throws UnknownHostException {
        // 13.5 验收 2 的地址（主机名形式在 WebUrlValidatorTest 覆盖）
        assertThat(blocked("127.0.0.1")).isTrue();
        assertThat(blocked("::1")).isTrue();
        assertThat(blocked("169.254.169.254")).isTrue();
        assertThat(blocked("10.0.0.1")).isTrue();
    }

    @Test
    void ipv4ReservedRanges_blocked() throws UnknownHostException {
        assertThat(blocked("0.0.0.0")).isTrue();
        assertThat(blocked("0.1.2.3")).isTrue();
        assertThat(blocked("10.255.255.255")).isTrue();
        assertThat(blocked("172.16.0.1")).isTrue();
        assertThat(blocked("172.31.255.255")).isTrue();
        assertThat(blocked("192.168.1.1")).isTrue();
        assertThat(blocked("100.64.0.1")).isTrue();
        assertThat(blocked("100.123.4.5")).isTrue();
        assertThat(blocked("100.127.255.255")).isTrue();
        assertThat(blocked("192.0.0.2")).isTrue();
        assertThat(blocked("192.0.2.1")).isTrue();
        assertThat(blocked("198.18.0.1")).isTrue();
        assertThat(blocked("198.19.255.255")).isTrue();
        assertThat(blocked("198.51.100.7")).isTrue();
        assertThat(blocked("203.0.113.9")).isTrue();
        assertThat(blocked("224.0.0.1")).isTrue();
        assertThat(blocked("239.1.2.3")).isTrue();
        assertThat(blocked("240.0.0.1")).isTrue();
        assertThat(blocked("249.200.1.1")).isTrue();
        assertThat(blocked("255.255.255.255")).isTrue();
    }

    @Test
    void ipv6Ranges_blocked() throws UnknownHostException {
        assertThat(blocked("::")).isTrue();
        assertThat(blocked("::1")).isTrue();
        assertThat(blocked("fc00::1")).isTrue();
        assertThat(blocked("fd12:3456:789a::1")).isTrue();
        assertThat(blocked("fe80::1")).isTrue();
        assertThat(blocked("ff02::1")).isTrue();
        assertThat(blocked("2001:db8::1")).isTrue();
        // NAT64（64:ff9b::/96 内嵌 169.254.169.254）
        assertThat(blocked("64:ff9b::a9fe:a9fe")).isTrue();
        assertThat(blocked("64:ff9b:1::a9fe:a9fe")).isTrue();
    }

    @Test
    void ipv4MappedIpv6_unwrappedAndJudgedAsIpv4() throws UnknownHostException {
        assertThat(blocked("::ffff:127.0.0.1")).isTrue();
        assertThat(blocked("::ffff:10.0.0.1")).isTrue();
        assertThat(blocked("::ffff:169.254.169.254")).isTrue();
        assertThat(blocked("::ffff:8.8.8.8")).isFalse();
    }

    @Test
    void publicAddresses_allowed() throws UnknownHostException {
        assertThat(blocked("8.8.8.8")).isFalse();
        assertThat(blocked("1.1.1.1")).isFalse();
        assertThat(blocked("93.184.215.14")).isFalse();
        assertThat(blocked("2606:4700::1111")).isFalse();
        assertThat(blocked("2620:0:2d0:200::7")).isFalse();
        // CGNAT 段外的 100.x
        assertThat(blocked("100.128.0.1")).isFalse();
        assertThat(blocked("100.63.255.254")).isFalse();
        // 240/4 之外的高位单播? 240/4 覆盖 240-255；239.x 属组播已覆盖。这里补 224/4 边界外
        assertThat(blocked("223.255.255.255")).isFalse();
    }

    @Test
    void rangeBoundaries_exactEdges() throws UnknownHostException {
        // 100.64.0.0/10 上边界是 100.127.255.255
        assertThat(blocked("100.64.0.0")).isTrue();
        assertThat(blocked("100.127.255.255")).isTrue();
        assertThat(blocked("100.128.0.0")).isFalse();
        // 198.18.0.0/15 上边界是 198.19.255.255
        assertThat(blocked("198.18.0.0")).isTrue();
        assertThat(blocked("198.19.255.255")).isTrue();
        assertThat(blocked("198.20.0.0")).isFalse();
    }
}
