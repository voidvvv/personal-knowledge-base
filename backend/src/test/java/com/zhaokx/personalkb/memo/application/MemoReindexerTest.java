package com.zhaokx.personalkb.memo.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.document.application.IngestionWorker;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * F1 回归：重新索引必须在独立新事务里提交 PENDING + ingestRevision 之后才入队；
 * 旧实现先 prepare 再直接 enqueue，afterCommit 绑定连接上的更新与 worker claim 有竞态。
 */
class MemoReindexerTest {

    private static final UUID MEMO_ID = UUID.randomUUID();

    private final DocumentRepository documentRepository = mock(DocumentRepository.class);
    private final IngestionWorker ingestionWorker = mock(IngestionWorker.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private MemoReindexer reindexer() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new MemoReindexer(documentRepository, ingestionWorker, transactionManager);
    }

    @Test
    void prepareCommitsBeforeEnqueue() {
        when(documentRepository.prepareMemoReindex(MEMO_ID)).thenReturn(true);
        when(ingestionWorker.enqueue(MEMO_ID)).thenReturn(true);

        reindexer().request(MEMO_ID);

        InOrder order = inOrder(transactionManager, documentRepository, ingestionWorker);
        order.verify(transactionManager).getTransaction(any());
        order.verify(documentRepository).prepareMemoReindex(MEMO_ID);
        order.verify(transactionManager).commit(any());
        order.verify(ingestionWorker).enqueue(MEMO_ID);
    }

    @Test
    void prepareFailed_doesNotEnqueue() {
        when(documentRepository.prepareMemoReindex(MEMO_ID)).thenReturn(false);

        reindexer().request(MEMO_ID);

        verify(ingestionWorker, never()).enqueue(any());
        verify(transactionManager).commit(any());
    }

    @Test
    void enqueueRejected_isNotFatal() {
        when(documentRepository.prepareMemoReindex(MEMO_ID)).thenReturn(true);
        when(ingestionWorker.enqueue(MEMO_ID)).thenReturn(false);

        reindexer().request(MEMO_ID);

        verify(ingestionWorker).enqueue(MEMO_ID);
    }
}
