package com.zhaokx.personalkb.webingest.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.webingest.infrastructure.StandardPrivateAddressPolicy;
import com.zhaokx.personalkb.webingest.infrastructure.HtmlTextExtractor;
import java.security.NoSuchAlgorithmException;
import com.zhaokx.personalkb.common.config.WebIngestProperties;
import com.zhaokx.personalkb.document.application.IngestionWorker;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.document.domain.SourceType;
import com.zhaokx.personalkb.document.domain.WebPageContentStore;
import com.zhaokx.personalkb.webingest.domain.FetchedPage;
import com.zhaokx.personalkb.webingest.domain.PageFetchException;
import com.zhaokx.personalkb.webingest.domain.PageFetcher;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 8.2 提交编排（单元级）：重定向逐跳校验、去重与更新、无正文失败落库、提交期错误码。 */
class WebPageIngestServiceTest {

    private static final String PAGE_HTML = """
            <html><head><title>单元夹具页</title></head>
            <body><article><h1>标题</h1><p>这是足够长的正文内容，包含可检索的文本。</p></article></body></html>
            """;
    private static final byte[] PAGE_BYTES = PAGE_HTML.getBytes(StandardCharsets.UTF_8);
    private static final URI START_URI = URI.create("http://public.example/page");
    private static final UUID CATEGORY_ID = UUID.randomUUID();

    private DocumentRepository documentRepository;
    private WebPageContentStore contentStore;
    private IngestionWorker worker;
    private ScriptedFetcher fetcher;
    private WebPageIngestService service;

    @BeforeEach
    void setUp() {
        documentRepository = mock(DocumentRepository.class);
        contentStore = mock(WebPageContentStore.class);
        worker = mock(IngestionWorker.class);
        fetcher = new ScriptedFetcher();
        var resolver = new MappingHostResolver();
        var validator = new WebUrlValidator(resolver, new StandardPrivateAddressPolicy(),
                new WebIngestProperties(true, 3, 5, 15, 5_242_880L, 60, List.of("blocked.example")));
        service = new WebPageIngestService(validator, fetcher, new HtmlTextExtractor(),
                documentRepository, contentStore, worker,
                new WebIngestProperties(true, 3, 5, 15, 5_242_880L, 60, List.of()));
    }

    @Test
    void submit_newUrl_createsPendingDocumentAndQueues() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        when(documentRepository.findWebByCategoryAndUrl(CATEGORY_ID, START_URI.toASCIIString()))
                .thenReturn(Optional.empty());
        var result = service.submit(START_URI.toASCIIString(), CATEGORY_ID);
        assertThat(result.changed()).isTrue();
        assertThat(result.status()).isEqualTo("PENDING");
        var inserted = captureInserted();
        assertThat(inserted.sourceType()).isEqualTo(SourceType.WEB);
        assertThat(inserted.status()).isEqualTo(DocumentStatus.PENDING);
        assertThat(inserted.sourceUrl()).isEqualTo(START_URI.toASCIIString());
        assertThat(inserted.contentSha256()).isEqualTo(sha256Of(PAGE_BYTES));
        verify(contentStore).save(any(), any());
        verify(worker).enqueue(inserted.id());
    }

    @Test
    void submit_sameSha_returnsUnchangedWithoutReprocessing() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        var existing = webDoc(sha256Of(PAGE_BYTES), "READY", null, null);
        when(documentRepository.findWebByCategoryAndUrl(any(), any())).thenReturn(Optional.of(existing));
        var result = service.submit(START_URI.toASCIIString(), CATEGORY_ID);
        assertThat(result.changed()).isFalse();
        assertThat(result.status()).isEqualTo("READY");
        verify(documentRepository, never()).insert(any());
        verify(contentStore, never()).save(any(), any());
        verify(worker, never()).enqueue(any());
    }

    @Test
    void submit_contentChanged_updatesForReprocessAndQueues() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        var existing = webDoc(sha256Of("old".getBytes(StandardCharsets.UTF_8)), "READY", null, null);
        when(documentRepository.findWebByCategoryAndUrl(any(), any())).thenReturn(Optional.of(existing));
        var result = service.submit(START_URI.toASCIIString(), CATEGORY_ID);
        assertThat(result.changed()).isTrue();
        assertThat(result.status()).isEqualTo("PENDING");
        verify(documentRepository).updateWebContentForReprocess(any(), any(), any(), anyLong(), any());
        verify(contentStore).save(any(), any());
        verify(worker).enqueue(existing.id());
    }

    @Test
    void submit_pageWithoutText_createsFailedRecordWithoutQueueing() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        when(documentRepository.findWebByCategoryAndUrl(any(), any())).thenReturn(Optional.empty());
        fetcher.script(START_URI, new FetchedPage(200, "text/html", null,
                "<html><body><script>x=1</script></body></html>".getBytes(StandardCharsets.UTF_8)));
        var result = service.submit(START_URI.toASCIIString(), CATEGORY_ID);
        assertThat(result.changed()).isTrue();
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.errorCode()).isEqualTo("WEB_PAGE_NO_TEXT");
        assertThat(result.errorMessage()).contains("JavaScript");
        var inserted = captureInserted();
        assertThat(inserted.status()).isEqualTo(DocumentStatus.FAILED);
        assertThat(inserted.errorCode()).isEqualTo("WEB_PAGE_NO_TEXT");
        verify(worker, never()).enqueue(any());
    }

    @Test
    void submit_redirectToInternal_blockedBeforeSecondFetch() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        fetcher.script(START_URI, new FetchedPage(302, null, "http://10.0.0.1/x", new byte[0]));
        assertThatThrownBy(() -> service.submit(START_URI.toASCIIString(), CATEGORY_ID))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.WEB_URL_BLOCKED));
        assertThat(fetcher.uris).hasSize(1);
    }

    @Test
    void submit_redirectTooMany_rejectedWith502() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        var loopPage = new FetchedPage(302, null, "/next", new byte[0]);
        fetcher.scriptAlways(loopPage);
        assertThatThrownBy(() -> service.submit(START_URI.toASCIIString(), CATEGORY_ID))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.WEB_REDIRECT_TOO_MANY));
        assertThat(fetcher.uris).hasSize(4);
    }

    @Test
    void submit_fetchTimeout_mapsToWebFetchTimeout() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        fetcher.throwOnNext = new PageFetchException(ErrorCode.WEB_FETCH_TIMEOUT, "超时");
        assertThatThrownBy(() -> service.submit(START_URI.toASCIIString(), CATEGORY_ID))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.WEB_FETCH_TIMEOUT));
    }

    @Test
    void submit_finalResponse404_rejectedWithWebFetchFailed() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        fetcher.script(START_URI, new FetchedPage(404, "text/html", null,
                "<html><head><title>不存在</title></head><body><p>错误页</p></body></html>"
                        .getBytes(StandardCharsets.UTF_8)));
        assertThatThrownBy(() -> service.submit(START_URI.toASCIIString(), CATEGORY_ID))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.WEB_FETCH_FAILED);
                    assertThat(ex.getMessage()).contains("404");
                });
        verify(documentRepository, never()).insert(any());
    }

    @Test
    void submit_fetchBudgetExhausted_mapsToWebFetchTimeout() throws Exception {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        fetcher.scriptAlways(new FetchedPage(302, null, "/next", new byte[0]));
        fetcher.sleepMillisPerFetch = 400;
        var validator = new WebUrlValidator(new MappingHostResolver(), new StandardPrivateAddressPolicy(),
                new WebIngestProperties(true, 3, 5, 15, 5_242_880L, 1, List.of()));
        var timed = new WebPageIngestService(validator, fetcher, new HtmlTextExtractor(),
                documentRepository, contentStore, worker,
                new WebIngestProperties(true, 3, 5, 15, 5_242_880L, 1, List.of()));
        assertThatThrownBy(() -> timed.submit(START_URI.toASCIIString(), CATEGORY_ID))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.WEB_FETCH_TIMEOUT));
        verify(documentRepository, never()).insert(any());
    }

    @Test
    void submit_nonHtmlContent_rejectedWith422() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        fetcher.script(START_URI, new FetchedPage(200, "application/pdf", null, new byte[0]));
        assertThatThrownBy(() -> service.submit(START_URI.toASCIIString(), CATEGORY_ID))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.WEB_CONTENT_TYPE_UNSUPPORTED));
        verify(documentRepository, never()).insert(any());
    }

    @Test
    void submit_categoryMissing_404WithoutFetch() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.submit(START_URI.toASCIIString(), CATEGORY_ID))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        assertThat(fetcher.uris).isEmpty();
    }

    @Test
    void submit_blockedUrl_rejectedWithoutFetch() {
        when(documentRepository.categoryExists(CATEGORY_ID)).thenReturn(true);
        assertThatThrownBy(() -> service.submit("http://127.0.0.1/", CATEGORY_ID))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.WEB_URL_BLOCKED));
        assertThat(fetcher.uris).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private Document captureInserted() {
        var captor = org.mockito.ArgumentCaptor.forClass(Document.class);
        verify(documentRepository).insert(captor.capture());
        return captor.getValue();
    }

    private Document webDoc(String sha, String status, String errorCode, String errorMessage) {
        return new Document(UUID.randomUUID(), CATEGORY_ID, SourceType.WEB, "旧标题",
                DocumentStatus.valueOf(status), errorCode, errorMessage, null, null, "text/html",
                10L, null, sha, START_URI.toASCIIString(), START_URI.toASCIIString(),
                5, 2, "mock-model", 1024, 1, 0, null, null, null);
    }

    private static String sha256Of(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** 按URI 脚本化响应的抓取桩：记录每次抓取的 URI 与预算。 */
    private static class ScriptedFetcher implements PageFetcher {
        final List<URI> uris = new CopyOnWriteArrayList<>();
        final List<java.time.Duration> budgets = new CopyOnWriteArrayList<>();
        final java.util.Map<URI, FetchedPage> script = new java.util.HashMap<>();
        volatile FetchedPage always;
        volatile PageFetchException throwOnNext;
        volatile long sleepMillisPerFetch;

        @Override
        public FetchedPage fetch(URI uri) {
            return fetch(uri, null);
        }

        @Override
        public FetchedPage fetch(URI uri, java.time.Duration budget) {
            budgets.add(budget);
            if (sleepMillisPerFetch > 0) {
                try {
                    Thread.sleep(sleepMillisPerFetch);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            uris.add(uri);
            if (always != null) {
                return always;
            }
            if (throwOnNext != null) {
                throw throwOnNext;
            }
            FetchedPage page = script.get(uri);
            if (page == null) {
                page = defaultPage();
            }
            return page;
        }

        void script(URI uri, FetchedPage page) {
            script.put(uri, page);
        }

        void scriptAlways(FetchedPage page) {
            this.always = page;
        }

        private FetchedPage defaultPage() {
            return new FetchedPage(200, "text/html", null, PAGE_BYTES);
        }
    }

    /** 解析桩：*.example → 公网地址；字面量与 IP 直写。 */
    private static class MappingHostResolver implements com.zhaokx.personalkb.webingest.domain.HostResolver {
        @Override
        public java.net.InetAddress[] resolve(String host) throws java.net.UnknownHostException {
            if (host.endsWith(".example")) {
                return new java.net.InetAddress[] { java.net.InetAddress.getByName("93.184.215.14") };
            }
            if (isNumericLiteral(host)) {
                return new java.net.InetAddress[] { java.net.InetAddress.getByName(host) };
            }
            throw new java.net.UnknownHostException(host);
        }

        private static boolean isNumericLiteral(String host) {
            return host.matches("[0-9.]+") || host.contains(":") || host.matches("[0-9a-fA-Fx]+");
        }
    }
}
