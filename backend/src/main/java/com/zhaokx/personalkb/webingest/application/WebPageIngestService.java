package com.zhaokx.personalkb.webingest.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.WebIngestProperties;
import com.zhaokx.personalkb.document.application.IngestionWorker;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.document.domain.WebPageContentStore;
import com.zhaokx.personalkb.webingest.domain.ExtractedWebPage;
import com.zhaokx.personalkb.webingest.infrastructure.HtmlTextExtractor;
import com.zhaokx.personalkb.webingest.domain.FetchedPage;
import com.zhaokx.personalkb.webingest.domain.PageFetchException;
import com.zhaokx.personalkb.webingest.domain.PageFetcher;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 8.2 网页采集（7.6 POST /api/v1/web-pages）：
 * 提交校验（同步）→ 抓取（每跳重新校验）→ 类型/大小限制 → 正文抽取 →
 * 新建或更新 WEB 文档 → 事务提交后入队。
 * 失败分工按 7.3/8.2：提交时能发现的直接报错不建记录；
 * 取到了页面但抽不出正文 → 建/更新记录置 FAILED(WEB_PAGE_NO_TEXT)，接口仍 202。
 */
@Service
public class WebPageIngestService {

    private static final Logger log = LoggerFactory.getLogger(WebPageIngestService.class);
    private static final List<String> ALLOWED_CONTENT_TYPES = List.of("text/html", "application/xhtml+xml");
    private static final String NO_TEXT_MESSAGE = "页面没有提取到正文，可能需要 JavaScript 渲染";

    private final WebUrlValidator urlValidator;
    private final PageFetcher pageFetcher;
    private final HtmlTextExtractor extractor;
    private final DocumentRepository documentRepository;
    private final WebPageContentStore contentStore;
    private final IngestionWorker worker;
    private final WebIngestProperties properties;

    public WebPageIngestService(WebUrlValidator urlValidator, PageFetcher pageFetcher,
            HtmlTextExtractor extractor, DocumentRepository documentRepository,
            WebPageContentStore contentStore, IngestionWorker worker,
            WebIngestProperties properties) {
        this.urlValidator = urlValidator;
        this.pageFetcher = pageFetcher;
        this.extractor = extractor;
        this.documentRepository = documentRepository;
        this.contentStore = contentStore;
        this.worker = worker;
        this.properties = properties;
    }

    /** 7.6 响应 data：status 为文档当前状态；changed=false 表示内容未变、不重新处理。 */
    public record WebPageIngestResult(UUID documentId, String status, String errorCode,
            String errorMessage, String title, boolean changed) {
    }

    @Transactional
    public WebPageIngestResult submit(String rawUrl, UUID categoryId) {
        if (!documentRepository.categoryExists(categoryId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "知识库不存在");
        }
        URI startUri = urlValidator.validate(rawUrl);
        FetchedTarget target;
        try {
            target = fetchFollowingRedirects(startUri);
        } catch (PageFetchException ex) {
            // 抓取层失败（不可达/超时/超限/连接时被 SSRF 拦截）→ 7.6 提交期错误码，不建记录
            throw new ApiException(ex.getErrorCode(), ex.getMessage());
        }
        requireSupportedContentType(target.page());
        String sha256 = sha256Hex(target.page().body());
        ExtractedWebPage extracted = extractor.extract(target.page().body(), hostOf(target.uri()));
        return storeOrUpdate(categoryId, startUri, target, sha256, extracted);
    }

    private WebPageIngestResult storeOrUpdate(UUID categoryId, URI normalizedUrl, FetchedTarget target,
            String sha256, ExtractedWebPage extracted) {
        documentRepository.lockCategory(categoryId);
        if (!documentRepository.categoryExists(categoryId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "知识库不存在");
        }
        Optional<Document> existing = documentRepository.findWebByCategoryAndUrl(
                categoryId, normalizedUrl.toASCIIString());
        if (existing.isPresent() && sha256.equals(existing.get().contentSha256())) {
            Document doc = existing.get();
            log.info("网页内容未变化，不重新处理: {}", doc.id());
            return new WebPageIngestResult(doc.id(), doc.status().name(), doc.errorCode(),
                    doc.errorMessage(), doc.title(), false);
        }
        boolean hasText = extracted.fullText().strip().length() >= HtmlTextExtractor.MIN_TEXT_CHARS;
        if (hasText) {
            return hasTextResult(categoryId, normalizedUrl, target, sha256, extracted, existing);
        }
        return noTextResult(categoryId, normalizedUrl, target, sha256, extracted, existing);
    }

    /** 有正文：新建 PENDING 文档或更新已有文档，正文块落库，事务提交后入队。 */
    private WebPageIngestResult hasTextResult(UUID categoryId, URI url, FetchedTarget target,
            String sha256, ExtractedWebPage extracted, Optional<Document> existing) {
        UUID documentId;
        if (existing.isEmpty()) {
            Document document = new Document(UUID.randomUUID(), categoryId, com.zhaokx.personalkb.document.domain.SourceType.WEB,
                    extracted.parsed().title(), DocumentStatus.PENDING, null, null,
                    null, null, target.page().contentType(), (long) target.page().body().length,
                    null, sha256, url.toASCIIString(), target.uri().toASCIIString(),
                    0, 0, null, null, 0, 0, null, null, null);
            documentRepository.insert(document);
            documentId = document.id();
        } else {
            documentId = existing.get().id();
            documentRepository.updateWebContentForReprocess(documentId, extracted.parsed().title(),
                    target.uri().toASCIIString(), (long) target.page().body().length, sha256);
        }
        contentStore.save(documentId, extracted.parsed());
        enqueueAfterCommit(documentId);
        return new WebPageIngestResult(documentId, DocumentStatus.PENDING.name(), null, null,
                extracted.parsed().title(), true);
    }

    /** 无正文（8.2）：新建或把已有文档置为 FAILED(WEB_PAGE_NO_TEXT)，不入队。 */
    private WebPageIngestResult noTextResult(UUID categoryId, URI url, FetchedTarget target,
            String sha256, ExtractedWebPage extracted, Optional<Document> existing) {
        String title = extracted.parsed().title();
        if (existing.isEmpty()) {
            Document document = new Document(UUID.randomUUID(), categoryId, com.zhaokx.personalkb.document.domain.SourceType.WEB,
                    title, DocumentStatus.FAILED, ErrorCode.WEB_PAGE_NO_TEXT.name(), NO_TEXT_MESSAGE,
                    null, null, target.page().contentType(), (long) target.page().body().length,
                    null, sha256, url.toASCIIString(), target.uri().toASCIIString(),
                    0, 0, null, null, 0, 0, null, null, null);
            documentRepository.insert(document);
            return new WebPageIngestResult(document.id(), DocumentStatus.FAILED.name(),
                    ErrorCode.WEB_PAGE_NO_TEXT.name(), NO_TEXT_MESSAGE, title, true);
        }
        documentRepository.markWebPageNoText(existing.get().id(),
                ErrorCode.WEB_PAGE_NO_TEXT.name(), NO_TEXT_MESSAGE);
        return new WebPageIngestResult(existing.get().id(), DocumentStatus.FAILED.name(),
                ErrorCode.WEB_PAGE_NO_TEXT.name(), NO_TEXT_MESSAGE, title, true);
    }

    /** 抓取并手动跟重定向：每跳完整 URL 校验；非 2xx 最终响应报 WEB_FETCH_FAILED 不建记录；总时长受 maxFetchDurationSeconds 限制。 */
    private FetchedTarget fetchFollowingRedirects(URI start) {
        long deadlineNanos = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(properties.maxFetchDurationSeconds());
        URI current = start;
        int redirects = 0;
        while (true) {
            Duration remaining = Duration.ofNanos(deadlineNanos - System.nanoTime());
            if (remaining.isZero() || remaining.isNegative()) {
                throw new PageFetchException(ErrorCode.WEB_FETCH_TIMEOUT,
                        "网页抓取总时长超过上限（" + properties.maxFetchDurationSeconds() + " 秒）");
            }
            FetchedPage page = pageFetcher.fetch(current, remaining);
            if (!page.isRedirect()) {
                if (!page.isSuccess()) {
                    throw new PageFetchException(ErrorCode.WEB_FETCH_FAILED,
                            "目标页面返回错误状态码 " + page.statusCode() + "，本次未采集");
                }
                return new FetchedTarget(current, page);
            }
            if (redirects >= properties.maxRedirects()) {
                throw new ApiException(ErrorCode.WEB_REDIRECT_TOO_MANY,
                        "重定向超过 " + properties.maxRedirects() + " 跳");
            }
            redirects++;
            current = urlValidator.validate(resolveRedirectTarget(current, page.location()).toASCIIString());
        }
    }

    /** Location 为相对路径时按当前 URI 解析；解析不出按 URL 不合法处理。 */
    private static URI resolveRedirectTarget(URI current, String location) {
        if (location == null || location.isBlank()) {
            throw new ApiException(ErrorCode.WEB_URL_INVALID, "重定向缺少 Location");
        }
        try {
            return current.resolve(location.trim());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.WEB_URL_INVALID, "重定向 Location 不合法");
        }
    }

    private static void requireSupportedContentType(FetchedPage page) {
        String contentType = page.contentType() == null ? "" : page.contentType();
        if (!ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw new ApiException(ErrorCode.WEB_CONTENT_TYPE_UNSUPPORTED,
                    "目标地址返回的不是网页内容（" + contentType + "）");
        }
    }

    private static String hostOf(URI uri) {
        return uri.getHost() == null ? uri.toASCIIString() : uri.getHost();
    }

    private static String sha256Hex(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private void enqueueAfterCommit(UUID documentId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    worker.enqueue(documentId);
                }
            });
        } else {
            worker.enqueue(documentId);
        }
    }

    /** 抓取的最终落点：最终 URI + 响应。 */
    private record FetchedTarget(URI uri, FetchedPage page) {
    }
}
