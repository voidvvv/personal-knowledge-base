package com.zhaokx.personalkb.webingest.infrastructure;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.webingest.domain.BlockedHostException;
import com.zhaokx.personalkb.webingest.domain.FetchedPage;
import com.zhaokx.personalkb.webingest.domain.PageFetchException;
import com.zhaokx.personalkb.webingest.domain.PageFetcher;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Locale;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;

/**
 * 8.2 安全抓取客户端（13.5 验收 6）：
 * - 校验型 DnsResolver 挂连接管理器（连接时校验，防 DNS 重绑定）
 * - 关闭自动重定向（重定向由应用服务逐跳手动处理并重新校验）
 * - 连接超时 5s / 响应超时 15s（10.2 可配）
 * - 响应体限长读取，超过上限抛 WEB_PAGE_TOO_LARGE
 * - 调用方传入剩余总时长预算时，读取带硬截止，超限抛 WEB_FETCH_TIMEOUT（防慢速滴流）
 * 失败统一翻译成 PageFetchException（携带提交期错误码）。
 */
public class SafePageFetcher implements PageFetcher, AutoCloseable {

    public static final String USER_AGENT = "PersonalKnowledgeBase/1.0";
    public static final String ACCEPT = "text/html,application/xhtml+xml";

    private final CloseableHttpClient httpClient;
    private final long maxContentBytes;

    public SafePageFetcher(CloseableHttpClient httpClient, long maxContentBytes) {
        this.httpClient = httpClient;
        this.maxContentBytes = maxContentBytes;
    }

    @Override
    public FetchedPage fetch(URI uri) {
        return fetch(uri, null);
    }

    @Override
    public FetchedPage fetch(URI uri, Duration remainingBudget) {
        // 预算为空 = 不限总时长（既有调用方的旧行为）；非空时按本次调用起点折算硬截止
        long deadlineNanos = remainingBudget == null
                ? 0L
                : System.nanoTime() + remainingBudget.toNanos();
        HttpGet get = new HttpGet(uri);
        get.setHeader("User-Agent", USER_AGENT);
        get.setHeader("Accept", ACCEPT);
        try {
            return httpClient.execute(get, response -> {
                String contentType = normalizeContentType(
                        response.getHeader("Content-Type"));
                String location = response.getHeader("Location") == null
                        ? null
                        : response.getHeader("Location").getValue();
                byte[] body = readBounded(response.getEntity(), deadlineNanos);
                return new FetchedPage(response.getCode(), contentType, location, body);
            });
        } catch (BlockedHostException ex) {
            throw new PageFetchException(ErrorCode.WEB_URL_BLOCKED,
                    "重定向目标指向内网或保留地址，已被安全策略拦截", ex);
        } catch (UnknownHostException ex) {
            throw new PageFetchException(ErrorCode.WEB_FETCH_FAILED, "目标页面无法访问：域名解析失败", ex);
        } catch (ConnectException ex) {
            throw new PageFetchException(ErrorCode.WEB_FETCH_FAILED, "目标页面无法访问：连接被拒绝", ex);
        } catch (ConnectTimeoutException ex) {
            // HC5 的 ConnectTimeoutException 继承 SocketTimeoutException，单独捕获取更准的语义
            throw new PageFetchException(ErrorCode.WEB_FETCH_TIMEOUT, "抓取目标页面超时", ex);
        } catch (SocketTimeoutException ex) {
            throw new PageFetchException(ErrorCode.WEB_FETCH_TIMEOUT, "抓取目标页面超时", ex);
        } catch (IOException ex) {
            throw new PageFetchException(ErrorCode.WEB_FETCH_FAILED, "目标页面无法访问", ex);
        }
    }

    /** 内容类型归一化：小写、去参数（"; charset=..."）。 */
    static String normalizeContentType(Header header) {
        if (header == null || header.getValue() == null || header.getValue().isBlank()) {
            return "";
        }
        String value = header.getValue().toLowerCase(Locale.ROOT).trim();
        int semicolon = value.indexOf(';');
        return semicolon < 0 ? value.trim() : value.substring(0, semicolon).trim();
    }

    /** 限长读取：读到上限即停（8.2），超过上限判 WEB_PAGE_TOO_LARGE；带预算时超时判 WEB_FETCH_TIMEOUT。 */
    private byte[] readBounded(HttpEntity entity, long deadlineNanos) throws IOException {
        if (entity == null) {
            return new byte[0];
        }
        try (InputStream content = entity.getContent()) {
            InputStream checked = deadlineNanos > 0
                    ? new DeadlineInputStream(content, deadlineNanos)
                    : content;
            byte[] read = checked.readNBytes((int) maxContentBytes + 1);
            if (read.length > (int) maxContentBytes) {
                throw new PageFetchException(ErrorCode.WEB_PAGE_TOO_LARGE,
                        "页面超过大小上限 " + maxContentBytes + " 字节");
            }
            return read;
        }
    }

    @Override
    public void close() throws Exception {
        httpClient.close();
    }

    /** 硬截止读取流：每次 read 前查总时长预算，超限抛 WEB_FETCH_TIMEOUT（防慢速滴流长时间占用线程）。 */
    private static final class DeadlineInputStream extends FilterInputStream {
        private final long deadlineNanos;

        DeadlineInputStream(InputStream in, long deadlineNanos) {
            super(in);
            this.deadlineNanos = deadlineNanos;
        }

        @Override
        public int read() throws IOException {
            checkDeadline();
            return super.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            checkDeadline();
            return super.read(b, off, len);
        }

        private void checkDeadline() throws IOException {
            if (System.nanoTime() >= deadlineNanos) {
                throw new PageFetchException(ErrorCode.WEB_FETCH_TIMEOUT,
                        "网页抓取总时长超过上限，已中止读取");
            }
        }
    }
}
