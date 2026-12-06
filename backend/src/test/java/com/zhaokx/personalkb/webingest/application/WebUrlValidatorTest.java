package com.zhaokx.personalkb.webingest.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.config.WebIngestProperties;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.webingest.domain.BlockedHostException;
import com.zhaokx.personalkb.webingest.domain.HostResolver;
import com.zhaokx.personalkb.webingest.infrastructure.StandardPrivateAddressPolicy;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 8.2 URL 校验 + 13.5 验收 2/3 的全部地址。
 * 解析层用桩：测试域名映射到固定地址，真实解析器不在单元测试里触网。
 */
class WebUrlValidatorTest {

    private static final Map<String, String> RESOLVE_TABLE = Map.of(
            "2130706433", "127.0.0.1",
            "127.1", "127.0.0.1",
            "public.example", "93.184.215.14",
            "private.example", "10.1.2.3",
            "metadata.google.internal", "169.254.169.254",
            "decoy.example", "8.8.8.8");

    private final HostResolver stubResolver = host -> {
        // 字面量地址（变形写法/IPv6）不经 DNS，直接还原；其余按表查
        if (isNumericLiteral(host)) {
            return new InetAddress[] { InetAddress.getByName(host) };
        }
        String mapped = RESOLVE_TABLE.get(host.toLowerCase());
        if (mapped != null) {
            return new InetAddress[] { InetAddress.getByName(mapped) };
        }
        throw new UnknownHostException(host);
    };

    private static boolean isNumericLiteral(String host) {
        return host.matches("[0-9.]+") || host.contains(":") || host.matches("[0-9a-fA-Fx]+");
    }

    private WebUrlValidator validator(List<String> extraBlocked) {
        return new WebUrlValidator(stubResolver, new StandardPrivateAddressPolicy(),
                new WebIngestProperties(true, 3, 5, 15, 5_242_880L, 60, extraBlocked));
    }

    private ErrorCode codeOf(String url, List<String> extraBlocked) {
        try {
            validator(extraBlocked).validate(url);
            return ErrorCode.OK;
        } catch (ApiException ex) {
            return ex.getErrorCode();
        }
    }

    @Test
    void acceptance2_malformedIntegerAndShortLoopbackHosts_blocked() {
        // 13.5 验收 2：十进制整数与省略写法经解析还原成 127.0.0.1 后被拦截
        assertThat(codeOf("http://2130706433/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        assertThat(codeOf("http://127.1/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
    }

    @Test
    void acceptance2_loopbackLinkLocalAndPrivateHosts_blocked() {
        assertThat(codeOf("http://127.0.0.1/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        assertThat(codeOf("http://localhost/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        assertThat(codeOf("http://localhost:8080/x", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        assertThat(codeOf("http://169.254.169.254/latest/meta-data/", List.of()))
                .isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        assertThat(codeOf("http://10.0.0.1/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        assertThat(codeOf("http://[::1]/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
    }

    @Test
    void hostnameBlacklist_blocked() {
        assertThat(codeOf("http://sub.localhost/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        assertThat(codeOf("http://printer.local/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        assertThat(codeOf("http://service.internal/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        assertThat(codeOf("http://metadata.google.internal/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        // 配置追加的黑名单
        assertThat(codeOf("http://legacy.example/", List.of("legacy.example")))
                .isEqualTo(ErrorCode.WEB_URL_BLOCKED);
        // 大小写与结尾点归一化
        assertThat(codeOf("http://LOCALHOST./", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
    }

    @Test
    void acceptance3_invalidUrls_rejected() {
        // 非 http/https 协议
        assertThat(codeOf("ftp://public.example/file", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        assertThat(codeOf("file:///etc/passwd", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        assertThat(codeOf("javascript:alert(1)", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        assertThat(codeOf("ws://public.example/", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        // 格式错误
        assertThat(codeOf("public.example/page", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        assertThat(codeOf("http://", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        assertThat(codeOf("http:///only-path", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        assertThat(codeOf("http:// public.example/", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        assertThat(codeOf(":", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        assertThat(codeOf("", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        // 携带用户名密码
        assertThat(codeOf("http://user:pass@public.example/", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        // 端口越界
        assertThat(codeOf("http://public.example:0/", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
        assertThat(codeOf("http://public.example:99999/", List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
    }

    @Test
    void acceptance3_over2048Chars_rejected() {
        String ok = "http://public.example/p?x=" + "a".repeat(2020);
        String tooLong = "http://public.example/p?x=" + "a".repeat(2030);
        assertThat(ok.length()).isLessThanOrEqualTo(WebUrlValidator.MAX_URL_CHARS);
        assertThat(codeOf(ok, List.of())).isEqualTo(ErrorCode.OK);
        assertThat(tooLong.length()).isGreaterThan(WebUrlValidator.MAX_URL_CHARS);
        assertThat(codeOf(tooLong, List.of())).isEqualTo(ErrorCode.WEB_URL_INVALID);
    }

    @Test
    void resolvedPrivateAddress_rejectedEvenWhenHostnameLooksPublic() {
        // 主机名没有黑名单词，但解析结果是内网地址
        assertThat(codeOf("http://private.example/", List.of())).isEqualTo(ErrorCode.WEB_URL_BLOCKED);
    }

    @Test
    void unresolvableHost_fetchFailed() {
        assertThat(codeOf("http://no-such-host.example/", List.of())).isEqualTo(ErrorCode.WEB_FETCH_FAILED);
    }

    @Test
    void validPublicUrl_normalizedAndReturned() throws Exception {
        URI uri = validator(List.of()).validate("HTTP://Public.Example/%E7%9F%A5%E8%AF%86?a=1");
        assertThat(uri.getScheme()).isEqualTo("http");
        assertThat(uri.getHost()).isEqualTo("public.example");
        // 落库/去重用的规范化形式：toASCIIString（punycode 主机 + 百分号转义路径）
        assertThat(uri.toASCIIString()).isEqualTo("http://public.example/%E7%9F%A5%E8%AF%86?a=1");
    }

    @Test
    void resolverReportingBlockedFlag_mapsToWebUrlBlocked() {
        HostResolver guarded = host -> {
            throw new BlockedHostException(host);
        };
        WebUrlValidator validator = new WebUrlValidator(guarded, new StandardPrivateAddressPolicy(),
                new WebIngestProperties(true, 3, 5, 15, 5_242_880L, 60, List.of()));
        assertThatThrownBy(() -> validator.validate("http://anything.example/"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getErrorCode())
                .isEqualTo(ErrorCode.WEB_URL_BLOCKED);
    }

    @Test
    void ipv6LiteralPublic_allowed() {
        assertThat(codeOf("http://[2606:4700::1111]/", List.of())).isEqualTo(ErrorCode.OK);
    }
}
