package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.common.config.RagProperties;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 17.8.3 状态机与失败路径的单元测试（mock 仓储/模型，不连库）。
 * 覆盖 READY 后才跑、关闭开关、旧版本任务丢弃、失败重试一次、不可解析、三项都不剩。
 */
class MemoOrganizeServiceTest {

    private static final UUID MEMO_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CATEGORY_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final Instant RECORDED_AT = Instant.parse("2026-12-10T03:30:00Z");

    private MemoRepository memoRepository;
    private MemoOrganizeRepository organizeRepository;
    private com.zhaokx.personalkb.memo.domain.MemoImageRepository imageRepository;
    private MemoOrganizeModelClient modelClient;
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        memoRepository = mock(MemoRepository.class);
        organizeRepository = mock(MemoOrganizeRepository.class);
        imageRepository = mock(com.zhaokx.personalkb.memo.domain.MemoImageRepository.class);
        modelClient = mock(MemoOrganizeModelClient.class);
        transactionTemplate = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<org.springframework.transaction.TransactionStatus> action =
                    invocation.getArgument(0);
            action.accept(null);
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
        when(organizeRepository.findRepresentativeVector(any())).thenReturn(Optional.empty());
        when(organizeRepository.isPublishedRevision(any(), anyInt())).thenReturn(true);
        when(organizeRepository.findSuggestions(any())).thenReturn(Optional.empty());
        when(organizeRepository.saveResult(any(), anyInt(), anyInt(), any(), anyString(), any()))
                .thenReturn(true);
        when(imageRepository.findByDocumentId(any())).thenReturn(List.of());
    }

    private MemoOrganizeService service(boolean enabled) {
        MemoProperties properties = new MemoProperties(4000, 10485760L, 9, 1073741824L, enabled, 3, 30);
        RagProperties rag = new RagProperties(true, 10, 5, 0.5, 0.5, 0, true, List.of("周"));
        return new MemoOrganizeService(properties, rag, memoRepository, organizeRepository,
                imageRepository, modelClient, transactionTemplate);
    }

    private MemoView view(int version, DocumentStatus status, MemoOrganizeStatus organizeStatus,
            String suggestions) {
        return new MemoView(MEMO_ID, CATEGORY_ID, "备忘", "旧号码月底停用，新号码 13800000000。",
                RECORDED_AT, RECORDED_AT, version, MemoKind.FACT, null, null, null, null, null,
                status, null, null, 1, organizeStatus, suggestions, true);
    }

    private void resolveView(MemoView memoView) {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(memoView));
    }

    @Test
    void staleVersionTaskIsDroppedWithoutCallingModel() {
        resolveView(view(5, DocumentStatus.READY, MemoOrganizeStatus.PENDING, "[]"));

        service(true).process(new MemoOrganizeJob(MEMO_ID, 4, 7));

        verifyNoInteractions(modelClient);
        verify(organizeRepository, never()).saveResult(any(), anyInt(), anyInt(), any(), anyString(), any());
    }

    @Test
    void notReadyTaskIsDropped() {
        resolveView(view(1, DocumentStatus.PROCESSING, MemoOrganizeStatus.PENDING, "[]"));

        service(true).process(new MemoOrganizeJob(MEMO_ID, 1, 2));

        verifyNoInteractions(modelClient);
        verify(organizeRepository, never()).saveResult(any(), anyInt(), anyInt(), any(), anyString(), any());
    }

    @Test
    void disabledSwitchDoesNotCallModelAndKeepsExistingSuggestions() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.PENDING,
                "[{\"type\":\"kind\",\"state\":\"PENDING\",\"value\":\"FACT\"}]"));

        service(false).process(new MemoOrganizeJob(MEMO_ID, 1, 2));

        verifyNoInteractions(modelClient);
        ArgumentCaptor<MemoOrganizeStatus> status = ArgumentCaptor.forClass(MemoOrganizeStatus.class);
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(organizeRepository).saveResult(eq(MEMO_ID), eq(1), eq(2), status.capture(),
                json.capture(), any());
        assertThat(status.getValue()).isEqualTo(MemoOrganizeStatus.SUCCEEDED);
        assertThat(json.getValue()).contains("\"state\":\"PENDING\"").contains("FACT");
    }

    @Test
    void modelFailureRetriesOnceThenMarksFailed() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.PENDING, "[]"));
        when(modelClient.complete(any(), eq(30))).thenThrow(new RuntimeException("upstream down"));

        service(true).process(new MemoOrganizeJob(MEMO_ID, 1, 2));

        verify(modelClient, times(2)).complete(any(), eq(30));
        verify(organizeRepository).saveResult(eq(MEMO_ID), eq(1), eq(2), eq(MemoOrganizeStatus.FAILED),
                eq("[]"), any());
    }

    @Test
    void unparsableOutputRetriesOnceThenMarksFailed() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.PENDING, "[]"));
        when(modelClient.complete(any(), eq(30))).thenReturn("抱歉，我无法给出建议");

        service(true).process(new MemoOrganizeJob(MEMO_ID, 1, 2));

        verify(modelClient, times(2)).complete(any(), eq(30));
        verify(organizeRepository).saveResult(eq(MEMO_ID), eq(1), eq(2), eq(MemoOrganizeStatus.FAILED),
                eq("[]"), any());
    }

    @Test
    void secondAttemptCanSucceed() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.PENDING, "[]"));
        when(modelClient.complete(any(), eq(30)))
                .thenReturn("不是 JSON")
                .thenReturn("{\"kind\":\"FACT\"}");

        service(true).process(new MemoOrganizeJob(MEMO_ID, 1, 2));

        verify(modelClient, times(2)).complete(any(), eq(30));
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(organizeRepository).saveResult(eq(MEMO_ID), eq(1), eq(2), eq(MemoOrganizeStatus.SUCCEEDED),
                json.capture(), any());
        assertThat(json.getValue()).contains("\"type\":\"kind\"").contains("FACT");
    }

    @Test
    void validObjectWithAllItemsDroppedIsNoSuggestionWithoutRetry() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.PENDING, "[]"));
        // evidence 不是正文子串：期限项被丢；其余为 null → 一项都不剩
        when(modelClient.complete(any(), eq(30))).thenReturn("""
                {"kind":null,"validity":{"validUntil":"2026-12-31","evidence":"编造的原文"},"supersede":null}
                """);

        service(true).process(new MemoOrganizeJob(MEMO_ID, 1, 2));

        verify(modelClient, times(1)).complete(any(), eq(30));
        verify(organizeRepository).saveResult(eq(MEMO_ID), eq(1), eq(2),
                eq(MemoOrganizeStatus.NO_SUGGESTION), eq("[]"), any());
    }

    @Test
    void enabledButAlreadySucceededDoesNotRunAgain() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.SUCCEEDED, "[]"));

        service(true).process(new MemoOrganizeJob(MEMO_ID, 1, 2));

        verifyNoInteractions(modelClient);
        verify(organizeRepository, never()).saveResult(any(), anyInt(), anyInt(), any(), anyString(), any());
    }

    @Test
    void recognizedImageTextIsFedToOrganizeModel() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.PENDING, "[]"));
        when(imageRepository.findByDocumentId(MEMO_ID)).thenReturn(List.of(
                new com.zhaokx.personalkb.memo.domain.MemoImage(UUID.randomUUID(), MEMO_ID, 1,
                        UUID.randomUUID() + ".jpg", "image/jpeg", 10L,
                        com.zhaokx.personalkb.memo.domain.MemoImageRecState.DONE,
                        "白板上写着周五前交方案", false, null, 1, null, null, null, RECORDED_AT,
                        RECORDED_AT)));
        when(modelClient.complete(any(), eq(30))).thenReturn("{\"kind\":\"EVENT\"}");

        service(true).process(new MemoOrganizeJob(MEMO_ID, 1, 2));

        ArgumentCaptor<com.zhaokx.personalkb.llm.ChatRequest> request =
                ArgumentCaptor.forClass(com.zhaokx.personalkb.llm.ChatRequest.class);
        verify(modelClient).complete(request.capture(), eq(30));
        String userMessage = request.getValue().turns().getFirst().content();
        assertThat(userMessage).contains("<image_text>").contains("白板上写着周五前交方案");
    }

    @Test
    void enqueueFailureSettlesAsFailed() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.PENDING, "[]"));

        service(true).markEnqueueFailed(new MemoOrganizeJob(MEMO_ID, 1, 2));

        verify(organizeRepository).saveResult(eq(MEMO_ID), eq(1), eq(2), eq(MemoOrganizeStatus.FAILED),
                eq("[]"), any());
    }

    @Test
    void stalePublishedRevisionIsDroppedWithoutCallingModel() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.PENDING, "[]"));
        when(organizeRepository.isPublishedRevision(MEMO_ID, 2)).thenReturn(false);

        service(true).process(new MemoOrganizeJob(MEMO_ID, 1, 2));

        verifyNoInteractions(modelClient);
        verify(organizeRepository, never()).saveResult(any(), anyInt(), anyInt(), any(), anyString(), any());
    }

    @Test
    void sameVersionNewPublishedRevisionRunsAndSavesWithThatRevision() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.PENDING, "[]"));
        when(imageRepository.findByDocumentId(MEMO_ID)).thenReturn(List.of(
                new com.zhaokx.personalkb.memo.domain.MemoImage(UUID.randomUUID(), MEMO_ID, 1,
                        UUID.randomUUID() + ".jpg", "image/jpeg", 10L,
                        com.zhaokx.personalkb.memo.domain.MemoImageRecState.DONE,
                        "新 OCR 文字", false, null, 1, null, null, null, RECORDED_AT, RECORDED_AT)));
        when(modelClient.complete(any(), eq(30))).thenReturn("{\"kind\":\"FACT\"}");

        service(true).process(new MemoOrganizeJob(MEMO_ID, 1, 3));

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(organizeRepository).saveResult(eq(MEMO_ID), eq(1), eq(3),
                eq(MemoOrganizeStatus.SUCCEEDED), json.capture(), any());
        assertThat(json.getValue()).contains("FACT");
    }

    @Test
    void newResultKeepsUserAdoptedSuggestionAndOnlyAddsUnhandledType() {
        resolveView(view(1, DocumentStatus.READY, MemoOrganizeStatus.PENDING, "[]"));
        when(modelClient.complete(any(), eq(30))).thenReturn(
                "{\"kind\":\"EVENT\",\"validity\":{\"validUntil\":\"2026-12-31\","
                        + "\"evidence\":\"旧号码月底停用\"}}");
        when(organizeRepository.findSuggestions(MEMO_ID)).thenReturn(Optional.of(
                "[{\"type\":\"kind\",\"state\":\"ADOPTED\",\"value\":\"FACT\"}]"));

        service(true).process(new MemoOrganizeJob(MEMO_ID, 1, 3));

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(organizeRepository).saveResult(eq(MEMO_ID), eq(1), eq(3),
                eq(MemoOrganizeStatus.SUCCEEDED), json.capture(), any());
        assertThat(json.getValue()).contains("\"state\":\"ADOPTED\"")
                .contains("\"value\":\"FACT\"")
                .contains("\"type\":\"validity\"")
                .doesNotContain("\"value\":\"EVENT\"");
    }
}
