package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository.PendingRecovery;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 启动恢复：READY 的持久 PENDING 按当前版本重投；有 ADOPTED/IGNORED 的保留用户决定收尾；
 * 非 READY 的置 FAILED；拿不到恢复锁的实例不扫描。不连库。
 */
class MemoOrganizeRecoveryTaskTest {

    private static final UUID MEMO_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private MemoOrganizeRepository repository;
    private MemoOrganizeWorker worker;
    private TransactionTemplate transactionTemplate;
    private MemoOrganizeRecoveryTask task;

    @BeforeEach
    void setUp() {
        repository = mock(MemoOrganizeRepository.class);
        worker = mock(MemoOrganizeWorker.class);
        transactionTemplate = mock(TransactionTemplate.class);
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(null);
        });
        task = new MemoOrganizeRecoveryTask(repository, worker, properties(true), transactionTemplate);
    }

    private static MemoProperties properties(boolean enabled) {
        return new MemoProperties(4000, 10485760L, 9, 1073741824L, enabled, 3, 30);
    }

    private PendingRecovery row(DocumentStatus status, boolean hasHandled) {
        return new PendingRecovery(MEMO_ID, 3, 4, status, hasHandled);
    }

    @Test
    void readyPendingIsRequeuedWithCurrentVersion() {
        when(repository.tryLockRecovery()).thenReturn(true);
        when(repository.findPendingForRecovery(anyInt())).thenReturn(List.of(row(DocumentStatus.READY, false)));

        MemoOrganizeRecoveryTask.RecoveryOutcome outcome = task.recover();

        verify(worker).enqueue(new MemoOrganizeJob(MEMO_ID, 3, 4));
        assertThat(outcome.requeued()).isEqualTo(1);
        assertThat(outcome.failed()).isZero();
    }

    @Test
    void handledSuggestionIsKeptAndSettledWithoutModelRun() {
        when(repository.tryLockRecovery()).thenReturn(true);
        when(repository.findPendingForRecovery(anyInt())).thenReturn(List.of(row(DocumentStatus.READY, true)));
        when(repository.settlePendingKeepingSuggestions(any(), anyInt(), anyInt(), any(Instant.class)))
                .thenReturn(true);

        MemoOrganizeRecoveryTask.RecoveryOutcome outcome = task.recover();

        verify(repository).settlePendingKeepingSuggestions(any(), anyInt(), anyInt(), any(Instant.class));
        verify(worker, never()).enqueue(any());
        assertThat(outcome.kept()).isEqualTo(1);
    }

    @Test
    void nonReadyPendingGoesToFailedTerminalState() {
        when(repository.tryLockRecovery()).thenReturn(true);
        when(repository.findPendingForRecovery(anyInt()))
                .thenReturn(List.of(row(DocumentStatus.FAILED, false)));
        when(repository.failPending(any(), anyInt(), any(Instant.class))).thenReturn(true);

        MemoOrganizeRecoveryTask.RecoveryOutcome outcome = task.recover();

        verify(repository).failPending(any(), anyInt(), any(Instant.class));
        verify(worker, never()).enqueue(any());
        assertThat(outcome.failed()).isEqualTo(1);
    }

    @Test
    void anotherInstanceHoldingRecoveryLockSkipsScan() {
        when(repository.tryLockRecovery()).thenReturn(false);

        MemoOrganizeRecoveryTask.RecoveryOutcome outcome = task.recover();

        verify(repository, never()).findPendingForRecovery(anyInt());
        verify(worker, never()).enqueue(any());
        assertThat(outcome).isEqualTo(new MemoOrganizeRecoveryTask.RecoveryOutcome(0, 0, 0));
    }

    @Test
    void disabledSwitchSkipsRecoveryAndModelCall() {
        MemoOrganizeRecoveryTask disabled =
                new MemoOrganizeRecoveryTask(repository, worker, properties(false), transactionTemplate);

        MemoOrganizeRecoveryTask.RecoveryOutcome outcome = disabled.recover();

        verify(repository, never()).tryLockRecovery();
        verify(repository, never()).findPendingForRecovery(anyInt());
        verify(worker, never()).enqueue(any());
        assertThat(outcome).isEqualTo(new MemoOrganizeRecoveryTask.RecoveryOutcome(0, 0, 0));
    }
}
