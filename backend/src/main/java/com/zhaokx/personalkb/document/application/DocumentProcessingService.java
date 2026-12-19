package com.zhaokx.personalkb.document.application;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.ChunkProperties;
import com.zhaokx.personalkb.common.config.IngestProperties;
import com.zhaokx.personalkb.common.config.ZhipuProperties;
import com.zhaokx.personalkb.document.domain.BlockType;
import com.zhaokx.personalkb.document.domain.ChunkDraft;
import com.zhaokx.personalkb.document.domain.ChunkInsert;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentFileType;
import com.zhaokx.personalkb.document.domain.DocumentParsingException;
import com.zhaokx.personalkb.document.domain.DocumentParserRegistry;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.DocumentTextRepository;
import com.zhaokx.personalkb.document.domain.MemoContentReader;
import com.zhaokx.personalkb.document.domain.MemoReadyEvent;
import com.zhaokx.personalkb.document.domain.ProcessingAbandonedException;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.domain.ParsedBlock;
import com.zhaokx.personalkb.document.domain.ParsedDocument;
import com.zhaokx.personalkb.document.domain.SourceType;
import com.zhaokx.personalkb.document.domain.StorageException;
import com.zhaokx.personalkb.document.domain.WebPageContentStore;
import com.zhaokx.personalkb.document.domain.TextSplitter;
import com.zhaokx.personalkb.llm.EmbeddingBatch;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import com.zhaokx.personalkb.llm.LlmException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 8.1 第三步：认领 → 解析（看门狗限时）→ 切片 → 存全文 → 批次向量化（并发）→
 * 一个事务里删旧切片、写新切片、置 READY。失败按 7.3 的文档级错误码落库。
 * 幂等：重试时旧切片先删后写，不会产生重复切片。
 */
@Service
public class DocumentProcessingService {

    public static final int PARSE_TIMEOUT_SECONDS = 60;
    public static final int PARSE_MAX_TOTAL_CHARS = 2_000_000;
    public static final String NO_TEXT_MESSAGE = "未提取到文本：文档无可提取文本，可能是扫描件，本期不支持 OCR";
    public static final String RESPONSE_INVALID_MESSAGE = "向量化服务返回数据异常";
    public static final String TOO_LARGE_MESSAGE = "文档过大（超过 200 万字符）";

    private static final Logger log = LoggerFactory.getLogger(DocumentProcessingService.class);

    private final DocumentRepository documentRepository;
    private final ChunkRepository chunkRepository;
    private final DocumentTextRepository documentTextRepository;
    private final FileStorage fileStorage;
    private final WebPageContentStore webPageContentStore;
    private final MemoContentReader memoContentReader;
    private final DocumentParserRegistry parserRegistry;
    private final EmbeddingGateway embeddingGateway;
    private final VectorBatchPlanner batchPlanner;
    private final TransactionTemplate transactionTemplate;
    private final TextSplitter splitter;
    private final ExecutorService parseExecutor;
    private final int embeddingConcurrency;
    private final int embeddingDimensions;
    private final String pipeline;
    private final String configuredModel;
    private final ApplicationEventPublisher eventPublisher;

    public DocumentProcessingService(DocumentRepository documentRepository, ChunkRepository chunkRepository,
            DocumentTextRepository documentTextRepository, FileStorage fileStorage,
            DocumentParserRegistry parserRegistry, EmbeddingGateway embeddingGateway,
            VectorBatchPlanner batchPlanner, ProcessingEvents processingEvents,
            ProcessingSettings settings, ContentStores contentStores) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.documentTextRepository = documentTextRepository;
        this.fileStorage = fileStorage;
        this.webPageContentStore = contentStores.webPages();
        this.memoContentReader = contentStores.memos();
        this.parserRegistry = parserRegistry;
        this.embeddingGateway = embeddingGateway;
        this.batchPlanner = batchPlanner;
        this.transactionTemplate = processingEvents.transactions();
        this.splitter = new TextSplitter(settings.chunk().targetChars(), settings.chunk().maxChars(),
                settings.chunk().overlapChars());
        this.parseExecutor = Executors.newFixedThreadPool(settings.ingest().workerThreads(),
                Thread.ofPlatform().name("ingest-parse-", 0).factory());
        this.embeddingConcurrency = settings.zhipu().concurrency();
        this.embeddingDimensions = settings.zhipu().embeddingDimensions();
        this.configuredModel = settings.zhipu().embeddingModel();
        this.pipeline = "split-v1/input-v1/" + settings.chunk() + "/" + embeddingDimensions + "/" + configuredModel;
        this.eventPublisher = processingEvents.events();
    }

    /** 入库处理要用的“事务 + 领域事件”两个横切能力，打包成一个参数对象（控制构造参数个数）。 */
    public record ProcessingEvents(TransactionTemplate transactions, ApplicationEventPublisher events) {
    }

    /** 入库处理所需的三个配置段（10.2），打包成一个参数对象。 */
    public record ProcessingSettings(ChunkProperties chunk, IngestProperties ingest, ZhipuProperties zhipu) {
    }

    /** 17.5.1 步骤 3 的正文读取来源（WEB 网页块、MEMO 备忘 SPI），打包成一个参数对象。 */
    public record ContentStores(WebPageContentStore webPages, MemoContentReader memos) {
    }

    public ProcessingOutcome process(UUID documentId) {
        DocumentRepository.Claim claim = documentRepository.claimPending(documentId).orElse(null);
        if (claim == null) {
            return ProcessingOutcome.notClaimed();
        }
        Document document = documentRepository.findById(documentId).orElseThrow();
        try {
            processClaimed(document, claim);
            return ProcessingOutcome.completed(claim);
        } catch (ProcessingAbandonedException ex) {
            log.info("文档 {} 处理中止: {}", documentId, ex.getMessage());
            return ProcessingOutcome.abandoned(claim);
        } catch (DocumentParsingException ex) {
            fail(documentId, claim, ex.getErrorCode(), ex.getMessage());
            return ProcessingOutcome.failed(claim);
        } catch (LlmException ex) {
            // B2（M2 评审）：保留适配器抛出的真实错误码与文案——重试耗尽由适配器报
            // EMBEDDING_FAILED（文案含"已自动重试 3 次"），未重试的上游错误保留
            // EMBEDDING_UPSTREAM_ERROR 等真实码，不再统一改写成"已自动重试 3 次"
            fail(documentId, claim, ex.getErrorCode(), ex.getMessage());
            return ProcessingOutcome.failed(claim);
        } catch (StorageException ex) {
            log.warn("文档 {} 存储读取失败: {}", documentId, ex.getMessage());
            fail(documentId, claim, ErrorCode.STORAGE_ERROR, "文件存储读写失败，请检查存储目录");
            return ProcessingOutcome.failed(claim);
        } catch (RuntimeException ex) {
            log.error("文档 {} 处理出现未预期异常", documentId, ex);
            fail(documentId, claim, ErrorCode.INTERNAL_ERROR, "处理失败，请查看服务端日志");
            return ProcessingOutcome.failed(claim);
        }
    }

    /** 一次处理的结果：只有认领成功且结束/失败后才允许复核“更新的发布代”。 */
    public record ProcessingOutcome(boolean claimed, int claimedRevision, Result result) {

        public enum Result {
            COMPLETED, ABANDONED, FAILED, NOT_CLAIMED
        }

        public static ProcessingOutcome completed(DocumentRepository.Claim claim) {
            return new ProcessingOutcome(true, claim.ingestRevision(), Result.COMPLETED);
        }

        public static ProcessingOutcome abandoned(DocumentRepository.Claim claim) {
            return new ProcessingOutcome(true, claim.ingestRevision(), Result.ABANDONED);
        }

        public static ProcessingOutcome failed(DocumentRepository.Claim claim) {
            return new ProcessingOutcome(true, claim.ingestRevision(), Result.FAILED);
        }

        public static ProcessingOutcome notClaimed() {
            return new ProcessingOutcome(false, -1, Result.NOT_CLAIMED);
        }

        /** 失去处理权的旧任务不得启动任意 PENDING（A1）；只允许正常结束/失败后复核更新代。 */
        public boolean mayRecheckNewerRevision() {
            return claimed && (result == Result.COMPLETED || result == Result.FAILED);
        }
    }

    private void processClaimed(Document document, DocumentRepository.Claim claim) {
        ParsedDocument parsed = loadParsed(document);
        heartbeat(document.id(), claim);
        String fullText = renderFullText(parsed);
        if (fullText.length() > PARSE_MAX_TOTAL_CHARS) {
            throw new DocumentParsingException(ErrorCode.PARSE_TOO_LARGE, TOO_LARGE_MESSAGE);
        }
        // 17.5.1 末尾的例外（备忘）：合成的文字为空时不报"没有提取到文本"，
        // 不写切片、直接置为完成、切片数记 0（纯图片备忘，识别完成会重新向量化）。
        if (document.sourceType() == SourceType.MEMO && parsed.blocks().isEmpty()) {
            writeEmptyMemoAtomically(document, claim);
            log.info("备忘 {} 合成文字为空，不写切片，直接置为完成（切片数 0）", document.id());
            return;
        }
        List<ChunkDraft> drafts = splitter.split(parsed);
        if (drafts.isEmpty()) {
            throw new DocumentParsingException(ErrorCode.PARSE_NO_TEXT, NO_TEXT_MESSAGE);
        }
        // docs/05 §2.9 复审阻塞项 1：备忘解析文本不在向量化前写；它和切片/发布代号一起
        // 放进最终认领事务，避免首次插入时 purge 看不到未提交行、旧任务在新发布后迟到。
        // 非备忘来源保持既有行为（解析文本早写，供失败后排查）。
        if (document.sourceType() != SourceType.MEMO) {
            documentTextRepository.upsert(document.id(), fullText);
        }
        List<ChunkInsert> inserts = vectorize(document, drafts, claim.ingestRevision(), () -> heartbeat(document.id(), claim));
        writeAtomically(document, claim, fullText.length(), inserts, fullText);
        log.info("文档 {} 处理完成：{} 字符，{} 切片", document.id(), fullText.length(), inserts.size());
    }

    private void writeEmptyMemoAtomically(Document document, DocumentRepository.Claim claim) {
        transactionTemplate.executeWithoutResult(status -> {
            documentRepository.lockCategory(document.categoryId());
            heartbeat(document.id(), claim);
            if (!documentTextRepository.upsertForClaim(claim, "")) {
                throw new ProcessingAbandonedException(document.id());
            }
            chunkRepository.deleteByDocument(document.id());
            if (!documentRepository.markReady(document.id(), claim.attempts(), claim.ingestRevision(),
                    0, 0, null, 0)) {
                throw new ProcessingAbandonedException(document.id());
            }
            publishMemoReady(document, claim);
        });
    }

    /** A1 + 17.5.3 心跳：条件刷新 updated_at；false = 处理权已丢失，中止处理。 */
    private void heartbeat(UUID documentId, DocumentRepository.Claim claim) {
        if (!documentRepository.refreshProcessingHeartbeat(documentId, claim.attempts(), claim.ingestRevision())) {
            throw new ProcessingAbandonedException(documentId);
        }
    }

    /**
     * 17.5.1 步骤 3：正文读取按来源分派——WEB 从网页正文块读回；备忘走 MemoContentReader
     * （不读文件，也不读网页正文）；UPLOAD 读文件解析。
     */
    private ParsedDocument loadParsed(Document document) {
        return switch (document.sourceType()) {
            case WEB -> webPageContentStore.find(document.id()).orElseThrow(
                    () -> new DocumentParsingException(ErrorCode.INTERNAL_ERROR, "网页正文数据缺失，请重新采集"));
            case MEMO -> loadMemoParsed(document);
            case UPLOAD -> parseWithTimeout(document.fileExtension(), fileStorage.read(document.storageKey()));
        };
    }

    /** 备忘正文：SPI 读回合成文字；行缺失按失败处理（17.5.1 步骤 3）。 */
    private ParsedDocument loadMemoParsed(Document document) {
        String text = memoContentReader.contentFor(document.id()).orElseThrow(
                () -> new DocumentParsingException(ErrorCode.INTERNAL_ERROR, "备忘数据缺失，请重新保存"));
        if (text.isBlank()) {
            return new ParsedDocument(document.title(), List.of());
        }
        return new ParsedDocument(document.title(),
                List.of(new ParsedBlock(BlockType.PARAGRAPH, text, 0)));
    }

    private ParsedDocument parseWithTimeout(String extension, byte[] content) {
        DocumentFileType fileType = DocumentFileType.fromExtension(extension)
                .orElseThrow(() -> new DocumentParsingException(ErrorCode.PARSE_UNSUPPORTED_FORMAT,
                        "暂不支持的文件类型: " + extension));
        Future<ParsedDocument> future = parseExecutor.submit(() -> parserRegistry.parse(fileType, content));
        try {
            return future.get(PARSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            throw new DocumentParsingException(ErrorCode.PARSE_TIMEOUT, "文档解析超时，已终止");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new DocumentParsingException(ErrorCode.INTERNAL_ERROR, "处理被中断", ex);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof DocumentParsingException parsingException) {
                throw parsingException;
            }
            throw new DocumentParsingException(ErrorCode.PARSE_ENCRYPTED_OR_CORRUPT, "文件已损坏，无法解析", ex.getCause());
        }
    }

    private static String renderFullText(ParsedDocument parsed) {
        StringBuilder text = new StringBuilder();
        for (ParsedBlock block : parsed.blocks()) {
            if (!text.isEmpty()) {
                text.append('\n');
            }
            text.append(block.text());
        }
        return text.toString();
    }

    record Prepared(String text, List<ChunkInsert> chunks, int reused) {}

    String pipeline(String pinnedVersion, String extension) {
        return pinnedVersion.isBlank() ? null : pipeline + "/" + extension + "/" + pinnedVersion;
    }

    String configuredModel() {
        return configuredModel;
    }

    Prepared prepareRevision(Document document, byte[] content, String extension, int generation, Runnable renew,
            java.util.Map<ChunkDraft, double[]> prior) {
        ParsedDocument parsed = parseWithTimeout(extension, content);
        renew.run();
        String text = renderFullText(parsed);
        if (text.length() > PARSE_MAX_TOTAL_CHARS) {
            throw new DocumentParsingException(ErrorCode.PARSE_TOO_LARGE, TOO_LARGE_MESSAGE);
        }
        List<ChunkDraft> drafts = splitter.split(parsed);
        if (drafts.isEmpty()) {
            throw new DocumentParsingException(ErrorCode.PARSE_NO_TEXT, NO_TEXT_MESSAGE);
        }
        List<ChunkDraft> missing = drafts.stream().filter(d -> !prior.containsKey(d)).toList();
        var fresh = missing.isEmpty() ? List.<ChunkInsert>of() : vectorize(document, missing, generation, renew);
        if (fresh.size() == drafts.size()) {
            return new Prepared(text, fresh, 0);
        }
        if (fresh.stream().anyMatch(chunk -> !chunk.embeddingModel().equals(configuredModel))) {
            return new Prepared(text, vectorize(document, drafts, generation, renew), 0);
        }
        List<ChunkInsert> result = new ArrayList<>();
        var iterator = fresh.iterator();
        for (ChunkDraft draft : drafts) {
            double[] cached = prior.get(draft);
            double[] vector = cached == null ? iterator.next().embedding() : cached;
            result.add(new ChunkInsert(UUID.randomUUID(), document.id(), document.categoryId(), result.size(),
                    draft.headingPath(), draft.content(), draft.content().length(), configuredModel, generation, vector));
        }
        return new Prepared(text, result, drafts.size() - fresh.size());
    }

    private List<ChunkInsert> vectorize(Document document, List<ChunkDraft> drafts, int generation, Runnable renew) {
        List<String> texts = drafts.stream().map(ChunkDraft::vectorizeText).toList();
        List<List<String>> batches = batchPlanner.plan(texts);
        ExecutorService batchExecutor = Executors.newFixedThreadPool(
                Math.min(embeddingConcurrency, Math.max(1, batches.size())),
                Thread.ofPlatform().name("ingest-embed-", 0).factory());
        try {
            List<Future<BatchResult>> futures = new ArrayList<>();
            int offset = 0;
            for (List<String> batch : batches) {
                List<String> batchTexts = List.copyOf(batch);
                futures.add(batchExecutor.submit(() -> embedBatch(batchTexts)));
                offset += batch.size();
            }
            List<ChunkInsert> inserts = new ArrayList<>(drafts.size());
            int draftIndex = 0;
            for (int b = 0; b < batches.size(); b++) {
                BatchResult result = awaitBatch(b, futures.get(b));
                renew.run();
                List<String> batch = batches.get(b);
                for (int j = 0; j < batch.size(); j++) {
                    ChunkDraft draft = drafts.get(draftIndex);
                    inserts.add(new ChunkInsert(UUID.randomUUID(), document.id(), document.categoryId(),
                            draftIndex, draft.headingPath(), draft.content(), draft.content().length(),
                            result.model(), generation, result.vectors().get(j)));
                    draftIndex++;
                }
            }
            if (inserts.size() != drafts.size()) {
                throw new IllegalStateException("切片数与向量数不一致");
            }
            return List.copyOf(inserts);
        } finally {
            batchExecutor.shutdownNow();
        }
    }

    private BatchResult embedBatch(List<String> texts) {
        EmbeddingBatch batch = embeddingGateway.embed(texts);
        validateBatch(texts, batch);
        return new BatchResult(batch.model(), batch.vectors());
    }

    private BatchResult awaitBatch(int batchNumber, Future<BatchResult> future) {
        try {
            return future.get();
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof LlmException llmException) {
                throw llmException;
            }
            throw new LlmException(ErrorCode.EMBEDDING_FAILED, "向量化失败", ex.getCause());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LlmException(ErrorCode.EMBEDDING_FAILED, "处理被中断", ex);
        } catch (RuntimeException ex) {
            log.warn("批次 {} 处理异常", batchNumber, ex);
            throw ex;
        }
    }

    /** 8.1 第五步的返回校验：条数一致、维度正确、无 NaN、范数大于 0。 */
    private void validateBatch(List<String> texts, EmbeddingBatch batch) {
        if (batch.vectors().size() != texts.size()) {
            throw new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, RESPONSE_INVALID_MESSAGE);
        }
        for (double[] vector : batch.vectors()) {
            if (vector.length != embeddingDimensions) {
                throw new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, RESPONSE_INVALID_MESSAGE);
            }
            double sumSquares = 0.0;
            for (double value : vector) {
                if (!Double.isFinite(value) || !Float.isFinite((float) value)) {
                    throw new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, RESPONSE_INVALID_MESSAGE);
                }
                sumSquares += value * value;
            }
            if (!Double.isFinite(sumSquares) || sumSquares <= 0.0) {
                throw new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, RESPONSE_INVALID_MESSAGE);
            }
        }
    }

    /** 8.1 第六步：一个事务内写解析文本（备忘）、删旧切片、批量插入新切片、置 READY。 */
    private void writeAtomically(Document document, DocumentRepository.Claim claim, long charCount,
            List<ChunkInsert> inserts, String fullText) {
        transactionTemplate.executeWithoutResult(status -> {
            documentRepository.lockCategory(document.categoryId());
            // A1 + 17.5.3：写切片前条件检查（兼心跳），失去处理权即中止（事务回滚，不写切片）
            heartbeat(document.id(), claim);
            if (document.sourceType() == SourceType.MEMO
                    && !documentTextRepository.upsertForClaim(claim, fullText)) {
                throw new ProcessingAbandonedException(document.id());
            }
            chunkRepository.deleteByDocument(document.id());
            chunkRepository.insertAll(inserts);
            if (!documentRepository.markReady(document.id(), claim.attempts(), claim.ingestRevision(),
                    charCount, inserts.size(), inserts.getFirst().embeddingModel(), embeddingDimensions)) {
                throw new ProcessingAbandonedException(document.id());
            }
            publishMemoReady(document, claim);
        });
    }

    /**
     * 17.8.1：备忘置 READY 的同一事务内发事件，由 memo 模块把 organize_status 置为 PENDING
     * 并在提交后入队；非备忘来源不发。放进同一事务是为了让「READY → 整理中」没有可见空窗，
     * 前端轮询不会在两者之间停住。
     */
    private void publishMemoReady(Document document, DocumentRepository.Claim claim) {
        if (document.sourceType() == SourceType.MEMO) {
            eventPublisher.publishEvent(new MemoReadyEvent(document.id(), document.categoryId(),
                    document.version(), claim.ingestRevision()));
        }
    }

    private void fail(UUID documentId, DocumentRepository.Claim claim, ErrorCode errorCode, String message) {
        log.warn("文档 {} 处理失败: {} - {}", documentId, errorCode, message);
        if (!documentRepository.markFailed(documentId, claim.attempts(), claim.ingestRevision(),
                errorCode.name(), message)) {
            log.info("文档 {} 失败落库被跳过：处理权已丢失（被巡检重置、被他人认领，或认领后被修改重新入队）",
                    documentId);
        }
    }

    private record BatchResult(String model, List<double[]> vectors) {
    }
}
