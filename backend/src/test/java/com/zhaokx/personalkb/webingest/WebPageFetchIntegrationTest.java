package com.zhaokx.personalkb.webingest;

import com.zhaokx.personalkb.webingest.domain.HostResolver;
import com.zhaokx.personalkb.webingest.domain.PrivateAddressPolicy;
import com.zhaokx.personalkb.webingest.infrastructure.StandardPrivateAddressPolicy;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 13.5 验收 1/4/7 + M2 交接项：本地 HTTP 夹具服务（不依赖外网）。
 * 解析桩把 *.test 指到本机夹具；地址策略仅对回环地址网开一面（其余段照 8.2 拦），
 * 因此"重定向到内网"用例照常被拦（internal.test → 10.0.0.1）。
 */
@org.springframework.boot.test.context.SpringBootTest(properties = {
        "app.web-ingest.response-timeout-seconds=1",
        "app.web-ingest.connect-timeout-seconds=1"})
@org.springframework.context.annotation.Import({
        com.zhaokx.personalkb.TestcontainersConfiguration.class,
        WebPageFetchIntegrationTest.StubConfig.class})
class WebPageFetchIntegrationTest extends com.zhaokx.personalkb.AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String HOST = "web-fixture.test";
    private static final long AWAIT_MS = 60000;

    private static HttpServer server;
    private static int port;
    private static volatile int closedPort;
    private final java.util.concurrent.atomic.AtomicInteger ipCounter = new java.util.concurrent.atomic.AtomicInteger(200);

    @Autowired
    private JdbcClient jdbcClient;

    @BeforeAll
    static void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.getInteger("test.http.port", 0)), 0);
        port = server.getAddress().getPort();
        registerContexts(server);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        try (var probe = new java.net.ServerSocket(Integer.getInteger("test.probe.port", 0))) {
            closedPort = probe.getLocalPort();
        }
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    private static void registerContexts(HttpServer server) {
        articleContext(server);
        server.createContext("/bodyonly", exchange -> respond(exchange, 200, "text/html; charset=utf-8",
                "<html><head><title>纯body页</title></head><body>"
                + "<p>只有 body 容器的页面第一段，长度足够用于切片。</p>"
                + "<p>第二段。</p></body></html>"));
        redirectContext(server);
        server.createContext("/redirect-internal", exchange -> respond(exchange, 302, null, "",
                "http://internal.test/secret"));
        server.createContext("/redirect-loop", exchange -> respond(exchange, 302, null, "", "/redirect-loop"));
        server.createContext("/pdf", exchange -> respond(exchange, 200, "application/pdf", "%PDF-1.4 fake"));
        server.createContext("/notfound", exchange -> respond(exchange, 404, "text/html; charset=utf-8",
                "<html><head><title>404 错误页</title></head><body><p>页面不存在</p></body></html>"));
        server.createContext("/notext", exchange -> respond(exchange, 200, "text/html; charset=utf-8",
                "<html><body><script>var a=1;</script></body></html>"));
        java.util.concurrent.atomic.AtomicInteger version = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/changing", exchange -> {
            int v = version.incrementAndGet();
            respond(exchange, 200, "text/html; charset=utf-8",
                    "<html><head><title>可变页 v" + v + "</title></head><body><p>这是第 " + v
                            + " 版页面正文内容，长度足够切片。</p></body></html>");
        });
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, "text/html", "<html><body><p>太慢了</p></body></html>");
        });
        server.createContext("/big", exchange -> {
            byte[] body = ("<html><body>" + "<p>大页面内容。</p>".repeat(220000)
                    + "</body></html>").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
    }

    private static void articleContext(HttpServer contextTarget) {
        contextTarget.createContext("/article", exchange -> respond(exchange, 200, "text/html; charset=utf-8",
                "<html><head><title>文章页标题</title></head><body>"
                + "<nav>导航噪音</nav>"
                + "<article><h1>文章页标题</h1><p>这是正文第一段，内容足够长可以切片。</p>"
                + "<p>正文第二段。</p></article>"
                + "<footer>页脚噪音</footer></body></html>"));
    }

    private static void redirectContext(HttpServer contextTarget) {
        contextTarget.createContext("/redirect", exchange -> respond(exchange, 302, null, "",
                "http://" + HOST + ":" + port + "/article"));
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status,
            String contentType, String body) throws java.io.IOException {
        respond(exchange, status, contentType, body, null);
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status,
            String contentType, String body, String location) throws java.io.IOException {
        if (contentType != null) {
            exchange.getResponseHeaders().set("Content-Type", contentType);
        }
        if (location != null) {
            exchange.getResponseHeaders().set("Location", location);
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
        exchange.close();
    }

    @Autowired
    private org.springframework.test.web.servlet.MockMvc mockMvc;

    private RequestPostProcessor nextIp() {
        String ip = "10.9." + ipCounter.getAndIncrement() + ".5";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private JsonNode post(String bodyJson, int expectedStatus) throws Exception {
        var result = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/web-pages")
                                .with(nextIp())
                                .contentType("application/json")
                                .content(bodyJson))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(expectedStatus))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode getDocument(String documentId, int expectedStatus) throws Exception {
        var result = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                        "/api/v1/documents/" + documentId).with(nextIp()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(expectedStatus))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String createCategory() throws Exception {
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var result = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/categories")
                                .with(nextIp())
                                .contentType("application/json")
                                .content("{\"name\":\"M3网页采集-" + suffix + "\", \"description\":\"M3 网页采集测试描述\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(201))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("id").asString();
    }

    private String webCollectBody(String url, String categoryId) {
        return "{\"url\":\"" + url + "\",\"categoryId\":\"" + categoryId + "\"}";
    }

    private long documentCount() throws Exception {
        var result = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                        "/api/v1/documents?page=1&limit=1").with(nextIp()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(200))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("total").asLong();
    }

    private String awaitTerminal(String documentId) throws Exception {
        long deadline = System.currentTimeMillis() + AWAIT_MS;
        String last = "";
        while (System.currentTimeMillis() < deadline) {
            last = getDocument(documentId, 200).path("data").path("status").asString();
            if ("READY".equals(last) || "FAILED".equals(last)) {
                return last;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("等待处理超时，最后状态: " + last);
    }

    @Test
    void articlePage_reachesReady_viaWebBranch() throws Exception {
        String categoryId = createCategory();
        var response = post("{\"url\":\"http://web-fixture.test:" + port + "/article\",\"categoryId\":\"" + categoryId + "\"}", 202);
        assertThat(response.path("success").asBoolean()).isTrue();
        String documentId = response.path("data").path("documentId").asString();
        assertThat(response.path("data").path("status").asString()).isEqualTo("PENDING");
        assertThat(awaitTerminal(documentId)).isEqualTo("READY");
        JsonNode doc = getDocument(documentId, 200);
        assertThat(doc.path("data").path("title").asString()).isEqualTo("文章页标题");
        assertThat(doc.path("data").path("chunkCount").asLong()).isGreaterThan(0);
        assertThat(doc.path("data").path("sourceType").asString()).isEqualTo("WEB");
        assertThat(doc.path("data").path("sourceUrl").asString()).isEqualTo("http://web-fixture.test:" + port + "/article");
    }

    @Test
    void bodyOnlyPage_reachesReady() throws Exception {
        String categoryId = createCategory();
        var response = post("{\"url\":\"http://web-fixture.test:" + port + "/bodyonly\",\"categoryId\":\"" + categoryId + "\"}", 202);
        String documentId = response.path("data").path("documentId").asString();
        assertThat(awaitTerminal(documentId)).isEqualTo("READY");
        assertThat(getDocument(documentId, 200).path("data").path("title").asString()).isEqualTo("纯body页");
    }

    @Test
    void redirectOnce_reachesReady_withFinalUrl() throws Exception {
        String categoryId = createCategory();
        var response = post("{\"url\":\"http://web-fixture.test:" + port + "/redirect\",\"categoryId\":\"" + categoryId + "\"}", 202);

        String documentId = response.path("data").path("documentId").asString();
        assertThat(awaitTerminal(documentId)).isEqualTo("READY");
        JsonNode doc = getDocument(documentId, 200);
        assertThat(doc.path("data").path("finalUrl").asString())
                .isEqualTo("http://web-fixture.test:" + port + "/article");
    }

    @Test
    void redirectInternalUrl_blockedWithCountUnchanged() throws Exception {
        String categoryId = createCategory();
        long before = documentCount();
        String target = "http://web-fixture.test:" + port + "/redirect-internal";
        var response = post(webCollectBody(target, categoryId), 422);
        assertThat(response.path("code").asString()).isEqualTo("WEB_URL_BLOCKED");
        assertThat(documentCount()).isEqualTo(before);
    }

    @Test
    void redirectLoop_rejectedWith502AndCountUnchanged() throws Exception {
        String categoryId = createCategory();
        long before = documentCount();
        var response = post("{\"url\":\"http://web-fixture.test:" + port + "/redirect-loop\",\"categoryId\":\"" + categoryId + "\"}", 502);
        assertThat(response.path("code").asString()).isEqualTo("WEB_REDIRECT_TOO_MANY");
        assertThat(documentCount()).isEqualTo(before);
    }

    @Test
    void unreachablePort_502FetchFailed_countUnchanged() throws Exception {
        String categoryId = createCategory();
        long before = documentCount();
        var response = post("{\"url\":\"http://web-fixture.test:" + closedPort + "/x\",\"categoryId\":\"" + categoryId + "\"}", 502);
        assertThat(response.path("code").asString()).isEqualTo("WEB_FETCH_FAILED");
        assertThat(documentCount()).isEqualTo(before);
    }

    @Test
    void slowResponse_504Timeout_countUnchanged() throws Exception {
        String categoryId = createCategory();
        long before = documentCount();
        var response = post("{\"url\":\"http://web-fixture.test:" + port + "/slow\",\"categoryId\":\"" + categoryId + "\"}", 504);
        assertThat(response.path("code").asString()).isEqualTo("WEB_FETCH_TIMEOUT");
        assertThat(documentCount()).isEqualTo(before);
    }

    @Test
    void pdfContent_422Unsupported_countUnchanged() throws Exception {
        String categoryId = createCategory();
        long before = documentCount();
        var response = post("{\"url\":\"http://web-fixture.test:" + port + "/pdf\",\"categoryId\":\"" + categoryId + "\"}", 422);
        assertThat(response.path("code").asString()).isEqualTo("WEB_CONTENT_TYPE_UNSUPPORTED");
        assertThat(documentCount()).isEqualTo(before);
    }

    @Test
    void http404Page_rejectedWithFetchFailed_countUnchanged() throws Exception {
        String categoryId = createCategory();
        long before = documentCount();
        var response = post("{\"url\":\"http://web-fixture.test:" + port + "/notfound\",\"categoryId\":\"" + categoryId + "\"}", 502);
        assertThat(response.path("code").asString()).isEqualTo("WEB_FETCH_FAILED");
        assertThat(documentCount()).isEqualTo(before);
    }

    @Test
    void oversizedPage_422TooLarge_countUnchanged() throws Exception {
        String categoryId = createCategory();
        long before = documentCount();
        var response = post("{\"url\":\"http://web-fixture.test:" + port + "/big\",\"categoryId\":\"" + categoryId + "\"}", 422);
        assertThat(response.path("code").asString()).isEqualTo("WEB_PAGE_TOO_LARGE");
        assertThat(documentCount()).isEqualTo(before);
    }

    @Test
    void sameUrlContentChanged_updatesExistingDocument() throws Exception {
        String categoryId = createCategory();
        String url = "http://web-fixture.test:" + port + "/changing";
        var first = post(webCollectBody(url, categoryId), 202);
        String docId = first.path("data").path("documentId").asString();
        assertThat(awaitTerminal(docId)).isEqualTo("READY");
        JsonNode doc1 = getDocument(docId, 200);
        assertThat(doc1.path("data").path("title").asString()).isEqualTo("可变页 v1");

        var second = post(webCollectBody(url, categoryId), 202);
        assertThat(second.path("data").path("changed").asBoolean()).isTrue();
        assertThat(second.path("data").path("documentId").asString()).isEqualTo(docId);
        assertThat(awaitTerminal(docId)).isEqualTo("READY");
        JsonNode doc2 = getDocument(docId, 200);
        assertThat(doc2.path("data").path("title").asString()).isEqualTo("可变页 v2");
        assertThat(doc2.path("data").path("chunkCount").asLong()).isGreaterThan(0);
    }

    @Test
    void pageWithoutText_failedRecordVisibleInList() throws Exception {
        String categoryId = createCategory();
        long before = documentCount();
        var response = post("{\"url\":\"http://web-fixture.test:" + port + "/notext\",\"categoryId\":\"" + categoryId + "\"}", 202);
        String documentId = response.path("data").path("documentId").asString();
        assertThat(response.path("data").path("status").asString()).isEqualTo("FAILED");
        assertThat(response.path("data").path("errorCode").asString()).isEqualTo("WEB_PAGE_NO_TEXT");
        assertThat(response.path("data").path("errorMessage").asString()).contains("JavaScript");
        assertThat(documentCount()).isEqualTo(before + 1);
        assertThat(getDocument(documentId, 200).path("data").path("errorMessage").asString()).contains("JavaScript");
    }

    /** 测试桩：*.test → 本机夹具；internal.test → 10.0.0.1（8.2 拦截用例的目标）。 */
    @TestConfiguration
    static class StubConfig {

        @Bean
        @Primary
        HostResolver testHostResolver() {
            return host -> {
                if (host.equalsIgnoreCase("internal.test")) {
                    return new InetAddress[] { InetAddress.getByName("10.0.0.1") };
                }
                if (host.toLowerCase(java.util.Locale.ROOT).endsWith(".test")) {
                    return new InetAddress[] { InetAddress.getByName("127.0.0.1") };
                }
                throw new UnknownHostException(host);
            };
        }

        /** 仅放行回环地址（连本地夹具），其余地址段照 8.2 拦截。 */
        @Bean
        @Primary
        PrivateAddressPolicy loopbackAllowedPolicy() {
            StandardPrivateAddressPolicy standard = new StandardPrivateAddressPolicy();
            return address -> {
                if (address.isLoopbackAddress()) {
                    return false;
                }
                return standard.isBlocked(address);
            };
        }
    }
}
