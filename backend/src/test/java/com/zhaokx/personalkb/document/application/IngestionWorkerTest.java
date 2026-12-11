package com.zhaokx.personalkb.document.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.config.IngestProperties;
import com.zhaokx.personalkb.document.application.DocumentProcessingService.ProcessingOutcome;
import com.zhaokx.personalkb.document.domain.DocumentRepository;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * F1 回归：worker 认领空跑（认领时还没看到刚提交的 PENDING）后，结束复核仍 PENDING
 * 会补投一次；只补投一次，不忙轮询。
 */
class IngestionWorkerTest {

    private static final UUID DOCUMENT_ID = UUID.randomUUID();

    @Test
    void newerRevisionPendingAfterCompletion_reenqueuesOnce() {
        DocumentProcessingService processingService = mock(DocumentProcessingService.class);
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        DocumentRepository.Claim claim = new DocumentRepository.Claim(DOCUMENT_ID, 1, 2);
        when(processingService.process(DOCUMENT_ID)).thenReturn(ProcessingOutcome.completed(claim));
        AtomicInteger checks = new AtomicInteger();
        when(documentRepository.isPendingWithRevisionNewerThan(DOCUMENT_ID, 2))
                .thenAnswer(invocation -> checks.incrementAndGet() == 1);
        IngestionWorker worker = new IngestionWorker(processingService, documentRepository,
                new IngestProperties(20, 5, 1, 900_000L));
        try {
            worker.enqueue(DOCUMENT_ID);
            verify(processingService, timeout(3000).times(2)).process(DOCUMENT_ID);
        } finally {
            worker.shutdown();
        }
    }

    @Test
    void abandonedOldTask_doesNotStartSameGenerationPending() {
        DocumentProcessingService processingService = mock(DocumentProcessingService.class);
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        DocumentRepository.Claim claim = new DocumentRepository.Claim(DOCUMENT_ID, 1, 2);
        when(processingService.process(DOCUMENT_ID)).thenReturn(ProcessingOutcome.abandoned(claim));
        when(documentRepository.isPendingWithRevisionNewerThan(any(), anyInt())).thenReturn(true);
        IngestionWorker worker = new IngestionWorker(processingService, documentRepository,
                new IngestProperties(20, 5, 1, 900_000L));
        try {
            worker.enqueue(DOCUMENT_ID);
            verify(processingService, timeout(3000)).process(DOCUMENT_ID);
            verify(processingService, times(1)).process(DOCUMENT_ID);
            verify(documentRepository, never()).isPendingWithRevisionNewerThan(any(), anyInt());
        } finally {
            worker.shutdown();
        }
    }

    @Test
    void startupResetsAllProcessingThenInspects() {
        DocumentProcessingService processingService = mock(DocumentProcessingService.class);
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        when(documentRepository.resetProcessingForRestart()).thenReturn(2);
        IngestionWorker worker = new IngestionWorker(processingService, documentRepository,
                new IngestProperties(20, 5, 1, 900_000L));
        try {
            worker.onApplicationReady();
            verify(documentRepository).resetProcessingForRestart();
            verify(documentRepository).findPendingIds(anyInt());
        } finally {
            worker.shutdown();
        }
    }

    @Test
    void noPendingAfterProcess_doesNotReenqueue() {
        DocumentProcessingService processingService = mock(DocumentProcessingService.class);
        DocumentRepository documentRepository = mock(DocumentRepository.class);
        DocumentRepository.Claim claim = new DocumentRepository.Claim(DOCUMENT_ID, 1, 2);
        when(processingService.process(DOCUMENT_ID)).thenReturn(ProcessingOutcome.completed(claim));
        when(documentRepository.isPendingWithRevisionNewerThan(any(), anyInt())).thenReturn(false);
        IngestionWorker worker = new IngestionWorker(processingService, documentRepository,
                new IngestProperties(20, 5, 1, 900_000L));
        try {
            worker.enqueue(DOCUMENT_ID);
            verify(processingService, timeout(3000)).process(DOCUMENT_ID);
            verify(processingService, times(1)).process(DOCUMENT_ID);
        } finally {
            worker.shutdown();
        }
    }
}
