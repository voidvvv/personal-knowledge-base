package com.zhaokx.personalkb.document.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.IngestProperties;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.domain.SourceType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 8.1 上传：校验（逐文件）→ 落盘 → 建记录（PENDING）→ 事务提交后入队。
 * 单个文件被拒不影响其他文件；记录插入失败时删除刚写入的文件。
 */
@Service
public class DocumentUploadService {

    private static final Logger log = LoggerFactory.getLogger(DocumentUploadService.class);

    private final DocumentRepository documentRepository;
    private final FileStorage fileStorage;
    private final FileValidator fileValidator;
    private final IngestionWorker worker;
    private final IngestProperties ingestProperties;
    private final TransactionTemplate transaction;

    public DocumentUploadService(DocumentRepository documentRepository, FileStorage fileStorage,
            FileValidator fileValidator, IngestionWorker worker, IngestProperties ingestProperties,
            TransactionTemplate transaction) {
        this.transaction = transaction;
        this.documentRepository = documentRepository;
        this.fileStorage = fileStorage;
        this.fileValidator = fileValidator;
        this.worker = worker;
        this.ingestProperties = ingestProperties;
    }

    public List<UploadOutcome> upload(UUID categoryId, List<UploadFile> files) {
        requireCategory(categoryId);
        if (files.isEmpty()) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "至少需要 1 个文件");
        }
        List<UploadOutcome> outcomes = new ArrayList<>();
        int processed = 0;
        for (UploadFile file : files) {
            if (processed >= ingestProperties.maxFilesPerRequest()) {
                outcomes.add(UploadOutcome.rejected(file.fileName(), ErrorCode.BAD_REQUEST,
                        "超出单次上传文件数上限 " + ingestProperties.maxFilesPerRequest() + " 个"));
                continue;
            }
            try {
                outcomes.add(transaction.execute(status -> {
                    documentRepository.lockCategory(categoryId);
                    requireCategory(categoryId);
                    List<String> keys = new ArrayList<>();
                    registerRollbackCleanup(keys);
                    UploadOutcome item = uploadOne(categoryId, file, keys);
                    if (!item.accepted()) {
                        status.setRollbackOnly();
                    } else {
                        enqueueAfterCommit(List.of(item));
                    }
                    return item;
                }));
            } catch (ApiException ex) {
                outcomes.add(UploadOutcome.rejected(file.fileName(), ex.getErrorCode(), ex.getMessage()));
            } catch (RuntimeException ex) {
                log.warn("上传事务未确认 categoryId={}", categoryId, ex);
                outcomes.add(UploadOutcome.rejected(file.fileName(), ErrorCode.STORAGE_ERROR, "上传未确认，请刷新后重试"));
            }
            processed++;
        }
        return List.copyOf(outcomes);
    }

    /**
     * B10：事务回滚（含提交失败）时删除本轮已落盘的文件，避免孤儿文件。
     * 逐文件"建记录失败即删"只覆盖 insert 抛错的路径；提交阶段失败时记录已随事务
     * 回滚，文件只能在这里兜底清理（尽力而为，删除失败仅记日志）。
     */
    private void registerRollbackCleanup(List<String> storageKeysWritten) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                for (String key : storageKeysWritten) {
                    try {
                        fileStorage.delete(key);
                    } catch (RuntimeException ex) {
                        log.warn("事务回滚后清理上传文件失败 storageKey={}", key, ex);
                    }
                }
            }
        });
    }

    private void requireCategory(UUID categoryId) {
        if (!documentRepository.categoryExists(categoryId)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "知识库不存在");
        }
    }

    private UploadOutcome uploadOne(UUID categoryId, UploadFile file, List<String> storageKeysWritten) {
        try {
            var validated = fileValidator.validate(file.fileName(), file.content());
            String digest = sha256Hex(file.content());
            UploadOutcome decision = checkConflict(categoryId, validated.fileName(), digest, file);
            if (decision != null) {
                return decision;
            }
            String storageKey = UUID.randomUUID() + "." + validated.extension();
            storageKeysWritten.add(storageKey);
            fileStorage.store(storageKey, file.content());
            Document document = new Document(UUID.randomUUID(), categoryId, SourceType.UPLOAD,
                    stripExtension(validated.fileName()), DocumentStatus.PENDING, null, null,
                    validated.fileName(), validated.extension(), validated.detectedMimeType(),
                    (long) file.content().length, storageKey, digest,
                    null, null, 0, 0, null, null, 0, 0, null, null, null);
            documentRepository.insert(document);
            if (file.requestId() != null) {
                documentRepository.recordCopy(categoryId, file.requestId(),
                        copyFingerprint(copyInput(categoryId, digest, validated.fileName()), file.copyBaseline()), document.id());
            }
            return UploadOutcome.accepted(validated.fileName(), document.id());
        } catch (ApiException ex) {
            return UploadOutcome.rejected(file.fileName(), ex.getErrorCode(), ex.getMessage());
        } catch (RuntimeException ex) {
            return UploadOutcome.rejected(file.fileName(), ErrorCode.STORAGE_ERROR, "文件存储读写失败，请检查存储目录");
        }
    }

    private void enqueueAfterCommit(List<UploadOutcome> outcomes) {
        List<UUID> acceptedIds = outcomes.stream()
                .filter(item -> item.accepted() && !item.unchanged())
                .map(UploadOutcome::documentId)
                .toList();
        if (acceptedIds.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    acceptedIds.forEach(worker::enqueue);
                }
            });
        } else {
            acceptedIds.forEach(worker::enqueue);
        }
    }

    private UploadOutcome checkConflict(UUID categoryId, String name, String digest, UploadFile file) {
        String input = copyInput(categoryId, digest, name);
        if (file.requestId() != null) {
            var receipt = documentRepository.copyReceipt(categoryId, file.requestId());
            if (receipt.isPresent()) {
                var prior = receipt.get();
                if (prior.documentId() != null && prior.fingerprint().equals(copyFingerprint(input, file.copyBaseline()))) {
                    return UploadOutcome.existing(name, prior.documentId());
                }
                return UploadOutcome.rejected(name, ErrorCode.DOCUMENT_STATE_CONFLICT, "请求参数变化或文档已失效");
            }
        }
        List<Document> matches = documentRepository.uploadMatches(categoryId, name, digest);
        StringBuilder scope = new StringBuilder(input);
        for (Document match : matches) {
            scope.append(':').append(match.id()).append(':').append(match.contentSha256())
                    .append(':').append(match.fileName());
        }
        String baseline = sha256Hex(scope.toString().getBytes(StandardCharsets.UTF_8));
        if (file.copyBaseline() != null) {
            if (matches.isEmpty() || !baseline.equals(file.copyBaseline())) {
                return UploadOutcome.rejected(name, ErrorCode.DOCUMENT_STATE_CONFLICT, "匹配已变化，请重新上传确认");
            }
            return null;
        }
        if (matches.isEmpty()) {
            return null;
        }
        var counts = documentRepository.wikiPageCounts(categoryId, matches.stream().map(Document::id).toList());
        List<Match> details = matches.stream().map(d -> Match.from(d, counts.getOrDefault(d.id(), 0L))).toList();
        Document first = matches.getFirst();
        if (matches.size() == 1 && name.equals(first.fileName()) && digest.equals(first.contentSha256())) {
            if (file.requestId() != null) {
                documentRepository.recordCopy(categoryId, file.requestId(), copyFingerprint(input, null), first.id());
            }
            return new UploadOutcome(name, true, first.id(), null, "已存在，未重复入队", true, baseline,
                    details);
        }
        String reason = matches.size() > 1 ? "存在多个匹配文档" :
                name.equals(first.fileName()) ? "同名文件内容不同" : "内容与已有文件相同";
        return new UploadOutcome(name, false, null, ErrorCode.DOCUMENT_STATE_CONFLICT, reason, false, baseline,
                details);
    }

    private static String copyInput(UUID categoryId, String digest, String name) {
        return categoryId + ":" + digest + ":" + name.length() + ":" + name;
    }

    private static String copyFingerprint(String input, String baseline) {
        return sha256Hex((input + ":" + (baseline == null ? "UPLOAD" : baseline)).getBytes(StandardCharsets.UTF_8));
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot <= 0 ? fileName : fileName.substring(0, dot);
    }

    private static String sha256Hex(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    /** 上传入参：文件名与字节（控制器从 multipart 转换）。 */
    public record UploadFile(String fileName, byte[] content, UUID requestId, String copyBaseline) {
        public UploadFile(String fileName, byte[] content) {
            this(fileName, content, null, null);
        }
    }

    public record Match(UUID id, String fileName, Long fileSize, DocumentStatus status,
            String digest, java.time.Instant createdAt, long wikiPages) {
        static Match from(Document doc, long pages) {
            return new Match(doc.id(), doc.fileName(), doc.fileSize(), doc.status(), doc.contentSha256(), doc.createdAt(), pages);
        }
    }

    /** 逐文件结果（7.5）。 */
    public record UploadOutcome(String fileName, boolean accepted, UUID documentId, ErrorCode code, String message,
            boolean unchanged, String copyBaseline, List<Match> matches) {

        static UploadOutcome existing(String name, UUID id) {
            return new UploadOutcome(name, true, id, null, "已存在，未重复入队", true, null, List.of());
        }

        static UploadOutcome accepted(String fileName, UUID documentId) {
            return new UploadOutcome(fileName, true, documentId, null, null, false, null, List.of());
        }

        /** 逐文件拒收结果（public：控制器对 multipart 读取失败的文件也要构造拒收行，见 B6）。 */
        public static UploadOutcome rejected(String fileName, ErrorCode code, String message) {
            return new UploadOutcome(fileName, false, null, code, message, false, null, List.of());
        }
    }
}
