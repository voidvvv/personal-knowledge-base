package com.zhaokx.personalkb.webingest.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.webingest.domain.BlockedHostException;
import com.zhaokx.personalkb.webingest.domain.HostResolver;
import com.zhaokx.personalkb.common.config.WebIngestProperties;
import com.zhaokx.personalkb.webingest.domain.PrivateAddressPolicy;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * 8.2 URL 校验：语法（只允许 http/https、无用户名密码、端口 1-65535、
 * 规范化后 <= 2048 字符）→ 主机名黑名单（localhost 及子域、.local、.internal、
 * metadata.google.internal、WEB_INGEST_EXTRA_BLOCKED_HOSTS）→ 解析全部 A/AAAA
 * 记录逐个过地址段清单（十进制/八进制/十六进制变形 IP 在解析层还原后判定）。
 * 失败抛 422 WEB_URL_INVALID / 422 WEB_URL_BLOCKED；解析失败按目标不可达处理（502）。
 */
@Component
public class WebUrlValidator {

    public static final int MAX_URL_CHARS = 2048;
    private static final int MAX_PORT = 65535;
    private static final int PORT_ABSENT = -1;
    private static final List<String> ALLOWED_SCHEMES = List.of("http", "https");
    private static final List<String> BASE_BLOCKED_HOSTS = List.of("localhost", "metadata.google.internal");
    private static final List<String> BLOCKED_HOST_SUFFIXES = List.of(".localhost", ".local", ".internal");
    private static final String BLOCKED_MESSAGE = "URL 指向内网、本机或保留地址，已被安全策略拦截";

    private final HostResolver hostResolver;
    private final PrivateAddressPolicy addressPolicy;
    private final List<String> extraBlockedHosts;

    public WebUrlValidator(HostResolver hostResolver, PrivateAddressPolicy addressPolicy,
            WebIngestProperties properties) {
        this.hostResolver = hostResolver;
        this.addressPolicy = addressPolicy;
        this.extraBlockedHosts = properties.extraBlockedHosts();
    }

    /** 校验并返回可直接用于抓取与落库的 URI。 */
    public URI validate(String rawUrl) {
        URI uri = parseStrictly(rawUrl);
        String host = hostOf(uri);
        checkHostBlacklist(host);
        requireAllAddressesPublic(host);
        return uri;
    }

    private URI parseStrictly(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw invalid("URL 不能为空");
        }
        URI parsed;
        try {
            parsed = new URI(rawUrl.trim());
        } catch (URISyntaxException ex) {
            throw invalid("URL 格式不正确");
        }
        String scheme = schemeOf(parsed);
        if (!ALLOWED_SCHEMES.contains(scheme)) {
            throw invalid("只允许 http 与 https 协议");
        }
        String host = hostOf(parsed);
        if (host == null || host.isBlank()) {
            throw invalid("URL 缺少主机名");
        }
        if (parsed.getUserInfo() != null) {
            throw invalid("URL 不允许携带用户名密码");
        }
        int port = parsed.getPort();
        if (port != PORT_ABSENT && (port < 1 || port > MAX_PORT)) {
            throw invalid("端口只允许默认值或 1-65535");
        }
        URI normalized = rebuildWithLowercaseSchemeAndHost(parsed, scheme, host);
        if (normalized.toASCIIString().length() > MAX_URL_CHARS) {
            throw invalid("URL 规范化后最长 " + MAX_URL_CHARS + " 个字符");
        }
        return normalized;
    }

    private static String schemeOf(URI uri) {
        return uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    }

    /**
     * 取主机名。java.net.URI 的主机名文法（RFC 2396）要求末级标签以字母开头，
     * 所以 "2130706433"、"127.1" 这类可解析的变形写法 getHost() 返回 null——
     * 这些恰恰是 8.2 要求识别的 SSRF 变形 IP，必须从 authority 手工提取。
     */
    private static String hostOf(URI uri) {
        String host = uri.getHost();
        if (host != null && !host.isBlank()) {
            return host;
        }
        String authority = uri.getAuthority();
        if (authority == null) {
            return null;
        }
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        if (authority.startsWith("[")) {
            int end = authority.indexOf(']');
            return end < 0 ? null : authority.substring(1, end);
        }
        int colon = authority.lastIndexOf(':');
        return colon <= 0 ? authority : authority.substring(0, colon);
    }

    /** 协议与主机名统一小写（同一个 URL 的大小写变体落库后按同一 key 去重）。 */
    private static URI rebuildWithLowercaseSchemeAndHost(URI parsed, String scheme, String host) {
        try {
            return new URI(scheme, null, host.toLowerCase(Locale.ROOT), parsed.getPort(),
                    parsed.getPath(), parsed.getQuery(), parsed.getFragment());
        } catch (URISyntaxException | IllegalArgumentException ex) {
            return parsed;
        }
    }

    private void checkHostBlacklist(String host) {
        String normalized = normalizeHost(host);
        if (BASE_BLOCKED_HOSTS.contains(normalized) || isSuffixBlocked(normalized)
                || extraBlockedHosts.contains(normalized)) {
            throw blocked();
        }
    }

    /** 小写化并去掉结尾的点；用于黑名单比对。 */
    private static String normalizeHost(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.endsWith(".") ? lower.substring(0, lower.length() - 1) : lower;
    }

    private static boolean isSuffixBlocked(String host) {
        return BLOCKED_HOST_SUFFIXES.stream().anyMatch(host::endsWith);
    }

    /** 8.2 第 4 点：解析全部记录并逐个校验，任何一个不是公网地址即拒绝。 */
    private void requireAllAddressesPublic(String host) {
        InetAddress[] addresses;
        try {
            addresses = hostResolver.resolve(host);
        } catch (BlockedHostException ex) {
            throw blocked();
        } catch (UnknownHostException ex) {
            // 域名解析失败：按"目标页面无法访问"处理（7.6 提交校验阶段，不建记录）
            throw new ApiException(ErrorCode.WEB_FETCH_FAILED, "目标页面无法访问：域名解析失败");
        }
        for (InetAddress address : addresses) {
            if (addressPolicy.isBlocked(address)) {
                throw blocked();
            }
        }
    }

    private static ApiException blocked() {
        return new ApiException(ErrorCode.WEB_URL_BLOCKED, BLOCKED_MESSAGE);
    }

    private static ApiException invalid(String reason) {
        return new ApiException(ErrorCode.WEB_URL_INVALID, "URL 不合法：" + reason);
    }
}
