package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.document.domain.MemoReadyEvent;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** 17.8.1 独立队列：关闭开关不置 PENDING、不入队；重复任务只跑一次。 */
class MemoOrganizeWorkerTest {

    private static final UUID MEMO_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CATEGORY_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private static MemoOrganizeWorker worker(boolean enabled, MemoOrganizeRepository repository,
            MemoOrganizeService service) {
        MemoProperties properties = new MemoProperties(4000, 10485760L, 9, 1073741824L, enabled, 3, 30);
        return new MemoOrganizeWorker(properties, repository, service);
    }

    @Test
    void disabledSwitchDoesNotMarkPendingOrEnqueue() {
        MemoOrganizeRepository repository = mock(MemoOrganizeRepository.class);
        MemoOrganizeService service = mock(MemoOrganizeService.class);
        MemoOrganizeWorker worker = worker(false, repository, service);
        try {
            worker.onMemoReady(new MemoReadyEvent(MEMO_ID, CATEGORY_ID, 0, 1));
            verifyNoInteractions(repository, service);
        } finally {
            worker.shutdown();
        }
    }

    @Test
    void versionAlreadyChangedDoesNotEnqueue() {
        MemoOrganizeRepository repository = mock(MemoOrganizeRepository.class);
        MemoOrganizeService service = mock(MemoOrganizeService.class);
        when(repository.markPending(any(), anyInt(), anyInt(), any(Instant.class))).thenReturn(false);
        MemoOrganizeWorker worker = worker(true, repository, service);
        try {
            worker.onMemoReady(new MemoReadyEvent(MEMO_ID, CATEGORY_ID, 3, 4));
            verify(repository).markPending(any(), anyInt(), anyInt(), any(Instant.class));
            verify(service, never()).process(any());
        } finally {
            worker.shutdown();
        }
    }

    @Test
    void alreadyPendingForCurrentVersionStillEnqueues() {
        MemoOrganizeRepository repository = mock(MemoOrganizeRepository.class);
        MemoOrganizeService service = mock(MemoOrganizeService.class);
        when(repository.markPending(any(), anyInt(), anyInt(), any(Instant.class))).thenReturn(false);
        when(repository.isPendingForVersionAndRevision(any(), anyInt(), anyInt())).thenReturn(true);
        MemoOrganizeWorker worker = worker(true, repository, service);
        try {
            worker.onMemoReady(new MemoReadyEvent(MEMO_ID, CATEGORY_ID, 3, 5));
            verify(service, timeout(2000)).process(new MemoOrganizeJob(MEMO_ID, 3, 5));
        } finally {
            worker.shutdown();
        }
    }

    @Test
    void duplicateJobsForSameVersionRunOnce() throws Exception {
        MemoOrganizeRepository repository = mock(MemoOrganizeRepository.class);
        MemoOrganizeService service = mock(MemoOrganizeService.class);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            started.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(service).process(any());
        MemoOrganizeWorker worker = worker(true, repository, service);
        try {
            MemoOrganizeJob job = new MemoOrganizeJob(MEMO_ID, 3, 4);
            assertThat(worker.enqueue(job)).isTrue();
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            // 同一条同版本重复入队：直接忽略
            assertThat(worker.enqueue(job)).isTrue();
            release.countDown();
            verify(service, times(1)).process(job);
        } finally {
            worker.shutdown();
        }
    }
}
