package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.document.application.IngestionWorker;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 17.9.1 第 5 步的重新向量化入口：图片文字变化后把文档置回待处理并交给入库 Worker，
 * <b>不动备忘版本号</b>（17.4.1）。入库代号加一（17.5.3），旧切片继续服务到新代号发布，
 * 因此旧识别/旧发布结果不会覆盖用户当前正文（docs/06 §2.1/§2.5）。
 *
 * <p>只在事务提交后调用；备忘已删除或不是备忘时静默跳过。入队失败不停留报错：
 * 文档停在待处理，由既有入库巡检重新入队。
 */
@Component
public class MemoReindexer {

    private static final Logger log = LoggerFactory.getLogger(MemoReindexer.class);

    private final DocumentRepository documentRepository;
    private final IngestionWorker ingestionWorker;
    /** 独立新事务：提交后才入队，避免 afterCommit 绑定连接上的 PENDING 更新晚于 worker claim。 */
    private final TransactionTemplate freshTransaction;

    public MemoReindexer(DocumentRepository documentRepository, IngestionWorker ingestionWorker,
            PlatformTransactionManager transactionManager) {
        this.documentRepository = documentRepository;
        this.ingestionWorker = ingestionWorker;
        this.freshTransaction = new TransactionTemplate(transactionManager);
        this.freshTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 重新合成正文与图片文字并重新向量化；不增加 version、不触发 409 冲突。 */
    public void request(UUID documentId) {
        try {
            Boolean prepared = freshTransaction.execute(status -> documentRepository.prepareMemoReindex(documentId));
            if (!Boolean.TRUE.equals(prepared)) {
                return;
            }
            if (!ingestionWorker.enqueue(documentId)) {
                log.info("备忘 {} 重新向量化入队失败，等待入库巡检", documentId);
            }
        } catch (RuntimeException ex) {
            log.warn("备忘 {} 重新向量化请求失败（不影响正文与旧版本检索）: {}", documentId, ex.getMessage());
        }
    }
}
