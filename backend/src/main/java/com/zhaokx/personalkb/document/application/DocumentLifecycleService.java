package com.zhaokx.personalkb.document.application;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.domain.CategoryDocumentKey;
import com.zhaokx.personalkb.document.domain.Document;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.document.domain.MemoContentReader;
import com.zhaokx.personalkb.document.domain.SourceType;
import com.zhaokx.personalkb.document.domain.FileStorage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 7.5 文档的删除与重试；以及 7.4 force 删除知识库时给 category 模块的清理接口
 * （CategoryDocumentCleanupPort）。PROCESSING 不允许删除或重试（409）。
 * 文件删除在事务提交后尽力而为，失败只记日志，保证幂等。
 * 强制删除收集存储键时把备忘图片的键一起收进来（17.10 第 20 行 / 20.5，经 MemoContentReader）。
 */
@Service
public class DocumentLifecycleService implements CategoryDocumentCleanupPort {

    private static final Logger log = LoggerFactory.getLogger(DocumentLifecycleService.class);

    private final DocumentRepository documentRepository;
    private final FileStorage fileStorage;
    private final IngestionWorker worker;
    private final MemoContentReader memoContentReader;

    public DocumentLifecycleService(DocumentRepository documentRepository, FileStorage fileStorage,
            IngestionWorker worker, MemoContentReader memoContentReader) {
        this.documentRepository = documentRepository;
        this.fileStorage = fileStorage;
        this.worker = worker;
        this.memoContentReader = memoContentReader;
    }

    @Transactional
    public Document delete(UUID id) {
        Document document = requireDocument(id);
        if (document.sourceType() == SourceType.MEMO) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "请通过备忘删除入口删除此备忘");
        }
        if (document.status() == DocumentStatus.PROCESSING) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "文档处理中，不能删除");
        }
        boolean deleted = documentRepository.deleteIfNotProcessing(id);
        if (!deleted) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "文档处理可能刚刚开始，请稍后再试");
        }
        if (document.storageKey() != null) {
            deleteFileAfterCommit(document.storageKey());
        }
        return document;
    }

    /** 7.5：只接受 FAILED；重置为 PENDING 并入队。 */
    @Transactional
    public void retry(UUID id) {
        Document document = requireDocument(id);
        if (document.status() != DocumentStatus.FAILED) {
            throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT, "只有失败状态的文档可以重试");
        }
        documentRepository.resetToPending(id);
        List<UUID> ids = List.of(id);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    ids.forEach(worker::enqueue);
                }
            });
        } else {
            ids.forEach(worker::enqueue);
        }
    }

    @Override
    public void lockCategory(UUID categoryId) {
        documentRepository.lockCategory(categoryId);
    }

    @Override
    public List<String> prepareCategoryDeletion(UUID categoryId) {
        List<String> storageKeys = new ArrayList<>();
        for (CategoryDocumentKey document : documentRepository.findCategoryDocumentKeys(categoryId)) {
            if (document.sourceType() == SourceType.MEMO) {
                // 20.5：先经 MemoContentReader 收进这条备忘图片的键（行随后随文档行级联删除，键就查不到了），
                // 再执行删除；文件在提交后按键尽力删除
                storageKeys.addAll(memoContentReader.imageStorageKeysFor(document.id()));
                documentRepository.deleteMemoDocument(document.id());
            } else if (document.storageKey() != null) {
                storageKeys.add(document.storageKey());
            }
        }
        return List.copyOf(storageKeys);
    }

    /** 7.4：删除原始文件（尽力而为，失败只记日志；文件不存在视为成功，保证幂等）。 */
    @Override
    public void deleteFiles(List<String> storageKeys) {
        for (String key : storageKeys) {
            try {
                fileStorage.delete(key);
            } catch (RuntimeException ex) {
                log.warn("删除原始文件失败（忽略）: {} - {}", key, ex.getMessage());
            }
        }
    }

    private Document requireDocument(UUID id) {
        return documentRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "文档不存在"));
    }

    private void deleteFileAfterCommit(String storageKey) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
    public void afterCommit() {
                    deleteFiles(List.of(storageKey));
                }
            });
        } else {
            deleteFiles(List.of(storageKey));
        }
    }
}
