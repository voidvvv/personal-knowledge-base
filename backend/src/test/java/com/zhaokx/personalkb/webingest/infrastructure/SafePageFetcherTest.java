package com.zhaokx.personalkb.webingest.infrastructure;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.webingest.domain.FetchedPage;
import com.zhaokx.personalkb.webingest.domain.PageFetchException;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 8.2 总时长预算（慢速滴流防护）：SafePageFetcher 在预算内读不完时中止并判 WEB_FETCH_TIMEOUT；
 * 正常页面带预算照常返回。用 JDK HttpServer 搭本地滴流服务，不依赖外网。
 */
class SafePageFetcherTest {

    private static final byte[] DRIP_BODY =
            ("p;").repeat(30000).getBytes(StandardCharsets.UTF_8);

    private static HttpServer server;
    private static SafePageFetcher fetcher;
    private static final AtomicInteger DRIP_CALLS = new AtomicInteger();
    private static volatile int port;

    @BeforeAll
    static void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.getInteger("test.http.port", 0)), 0);
        port = server.getAddress().getPort();
        server.createContext("/drip", exchange -> {
            DRIP_CALLS.incrementAndGet();
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, DRIP_BODY.length);
            OutputStream out = exchange.getResponseBody();
            for (int i = 0; i < DRIP_BODY.length; i += 300) {
                out.write(DRIP_BODY, i, Math.min(300, DRIP_BODY.length - i));
                out.flush();
                try {
                    Thread.sleep(60);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            out.close();
            exchange.close();
        });
        server.createContext("/fast", exchange -> {
            byte[] body = "<html><head><title>fast</title></head><body><p>quick page</p></body></html>".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();

        var client = HttpClients.custom()
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setRedirectsEnabled(false)
                        .setResponseTimeout(Timeout.ofSeconds(30))
                        .build())
                .build();
        fetcher = new SafePageFetcher(client, 1_000_000L);
    }

    @AfterAll
    static void stop() throws Exception {
        if (fetcher != null) {
            fetcher.close();
        }
        server.stop(0);
    }

    @Test
    void slowDrip_abortsAtBudget_webFetchTimeout() {
        long start = System.nanoTime();
        assertThatThrownBy(() -> fetcher.fetch(URI.create("http://127.0.0.1:" + port + "/drip"), Duration.ofSeconds(2)))
                .isInstanceOfSatisfying(PageFetchException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.WEB_FETCH_TIMEOUT);
                    assertThat(ex.getMessage()).contains("总时长");
                });
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;
        assertThat(elapsedMillis).isBetween(1500L, 15000L);
        assertThat(DRIP_CALLS.get()).isEqualTo(1);
    }

    @Test
    void fastPage_withBudget_returnsPage() {
        FetchedPage page = fetcher.fetch(URI.create("http://127.0.0.1:" + port + "/fast"), Duration.ofSeconds(10));
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.contentType()).isEqualTo("text/html");
        assertThat(new String(page.body(), StandardCharsets.UTF_8)).contains("quick page");
    }

    @Test
    void fastPage_noBudget_legacyOverloadStillWorks() {
        FetchedPage page = fetcher.fetch(URI.create("http://127.0.0.1:" + port + "/fast"));
        assertThat(page.statusCode()).isEqualTo(200);
    }
}
