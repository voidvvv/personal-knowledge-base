package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.config.MemoVisionProperties;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.memo.domain.Memo;
import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoImageRecognitionRequestedEvent;
import com.zhaokx.personalkb.memo.domain.MemoImageRecState;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 17.9 识别执行侧：逐张认领、成功/失败落库、开关复查、迟到结果不覆盖、完成后只重新向量化一次。
 */
class MemoImageRecognitionServiceTest {

    private static final UUID MEMO_ID = UUID.randomUUID();
    private static final UUID IMAGE_ID = UUID.randomUUID();
    private static final UUID CATEGORY_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-12T03:00:00Z");

    private final MemoRepository memoRepository = mock(MemoRepository.class);
    private final MemoImageRepository imageRepository = mock(MemoImageRepository.class);
    private final FileStorage fileStorage = mock(FileStorage.class);
    private final MemoVisionClient visionClient = mock(MemoVisionClient.class);
    private final MemoReindexer reindexer = mock(MemoReindexer.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);

    private MemoImageRecognitionService service(boolean enabled) {
        MemoVisionProperties properties = new MemoVisionProperties(
                enabled, "glm-4.1v-thinking-flash", 60, 300, 300_000L, false, 24, 86_400_000L, 600_000L);
        return new MemoImageRecognitionService(memoRepository, imageRepository, fileStorage,
                visionClient, properties, reindexer, eventPublisher);
    }

    private static Memo memo(boolean recognitionEnabled) {
        return new Memo(MEMO_ID, "正文", null, null, null, null, null, null,
                MemoOrganizeStatus.NONE, "[]", null, recognitionEnabled, NOW, NOW);
    }

    private static MemoView view(boolean recognitionEnabled) {
        return new MemoView(MEMO_ID, CATEGORY_ID, "备忘", "正文", NOW, NOW, 1, null,
                null, null, null, null, null, DocumentStatus.READY, null, null, 1,
                MemoOrganizeStatus.NONE, "[]", recognitionEnabled);
    }

    private static MemoImage pendingImage() {
        return new MemoImage(IMAGE_ID, MEMO_ID, 1, "key.jpg", "image/jpeg", 10L,
                MemoImageRecState.PENDING, null, false, null, 0, null, null, null, NOW, NOW);
    }

    @Test
    void processDocument_recognizesClaimsAndReindexesOnce() {
        when(memoRepository.findByDocumentId(MEMO_ID)).thenReturn(Optional.of(memo(true)));
        when(imageRepository.findReadyForRecognition(eq(MEMO_ID), any()))
                .thenReturn(List.of(pendingImage()))
                .thenReturn(List.of());
        when(imageRepository.claimForRecognition(eq(IMAGE_ID), any(), any())).thenReturn(true);
        when(fileStorage.read("key.jpg")).thenReturn(new byte[] {1, 2, 3});
        when(imageRepository.completeRecognition(eq(IMAGE_ID), any(), eq("识别文字"), any())).thenReturn(true);
        when(visionClient.describe(any(byte[].class), eq("image/jpeg"), eq(60))).thenReturn("识别文字");

        service(true).processDocument(MEMO_ID);

        verify(visionClient, times(1)).describe(any(byte[].class), eq("image/jpeg"), eq(60));
        verify(imageRepository, times(1)).completeRecognition(eq(IMAGE_ID), any(), eq("识别文字"), any());
        verify(reindexer, times(1)).request(MEMO_ID);
    }

    @Test
    void processDocument_retriesOnceThenMarksFailed() {
        when(memoRepository.findByDocumentId(MEMO_ID)).thenReturn(Optional.of(memo(true)));
        when(imageRepository.findReadyForRecognition(eq(MEMO_ID), any()))
                .thenReturn(List.of(pendingImage()))
                .thenReturn(List.of());
        when(imageRepository.claimForRecognition(eq(IMAGE_ID), any(), any())).thenReturn(true);
        when(fileStorage.read("key.jpg")).thenReturn(new byte[] {1});
        when(visionClient.describe(any(byte[].class), eq("image/jpeg"), eq(60)))
                .thenThrow(new IllegalStateException("上游 500"))
                .thenThrow(new IllegalStateException("上游 500"));
        when(imageRepository.failRecognition(eq(IMAGE_ID), any(), anyString(), any(), any())).thenReturn(true);

        service(true).processDocument(MEMO_ID);

        verify(visionClient, times(2)).describe(any(byte[].class), eq("image/jpeg"), eq(60));
        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        verify(imageRepository).failRecognition(eq(IMAGE_ID), any(), error.capture(), any(), any());
        assertThat(error.getValue()).contains("上游 500");
        // 失败不改合成文字，不做无意义的重新向量化（正文与已成功图片文字照常可检索）。
        verify(reindexer, never()).request(any());
    }

    @Test
    void processDocument_lateResultAfterUserEdit_doesNotReindex() {
        when(memoRepository.findByDocumentId(MEMO_ID)).thenReturn(Optional.of(memo(true)));
        when(imageRepository.findReadyForRecognition(eq(MEMO_ID), any()))
                .thenReturn(List.of(pendingImage()))
                .thenReturn(List.of());
        when(imageRepository.claimForRecognition(eq(IMAGE_ID), any(), any())).thenReturn(true);
        when(fileStorage.read("key.jpg")).thenReturn(new byte[] {1});
        when(visionClient.describe(any(byte[].class), eq("image/jpeg"), eq(60))).thenReturn("文字");
        // 人工改文字/删图/关开关已经清掉认领凭据：条件更新写入 0 行。
        when(imageRepository.completeRecognition(eq(IMAGE_ID), any(), any(), any())).thenReturn(false);

        service(true).processDocument(MEMO_ID);

        verify(reindexer, never()).request(any());
    }

    @Test
    void processDocument_globalSwitchOff_neverCallsModel() {
        when(memoRepository.findByDocumentId(MEMO_ID)).thenReturn(Optional.of(memo(true)));

        service(false).processDocument(MEMO_ID);

        verify(imageRepository, never()).findReadyForRecognition(any(), any());
        verify(visionClient, never()).describe(any(), any(), anyInt());
        verify(reindexer, never()).request(any());
    }

    @Test
    void processDocument_memoSwitchOff_neverCallsModel() {
        when(memoRepository.findByDocumentId(MEMO_ID)).thenReturn(Optional.of(memo(false)));

        service(true).processDocument(MEMO_ID);

        verify(imageRepository, never()).findReadyForRecognition(any(), any());
        verify(visionClient, never()).describe(any(), any(), anyInt());
    }

    @Test
    void processDocument_missingMemo_isNoOp() {
        when(memoRepository.findByDocumentId(MEMO_ID)).thenReturn(Optional.empty());

        service(true).processDocument(MEMO_ID);

        verify(visionClient, never()).describe(any(), any(), anyInt());
    }

    @Test
    void updateText_savesTextAndReindexes() {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(view(true)));
        when(imageRepository.updateRecognizedText(eq(MEMO_ID), eq(IMAGE_ID), eq("改过的字"), any()))
                .thenReturn(true);

        service(true).updateText(MEMO_ID, IMAGE_ID, "改过的字");

        verify(imageRepository).updateRecognizedText(eq(MEMO_ID), eq(IMAGE_ID), eq("改过的字"), any());
        verify(reindexer).request(MEMO_ID);
    }

    @Test
    void updateText_tooLongOrMissingImage_rejected() {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(view(true)));
        var service = service(true);
        assertThatThrownBy(() -> service.updateText(MEMO_ID, IMAGE_ID,
                "x".repeat(MemoImageRecognitionService.MAX_RECOGNIZED_TEXT_CHARS + 1)))
                .isInstanceOf(ApiException.class);
        when(imageRepository.updateRecognizedText(eq(MEMO_ID), eq(IMAGE_ID), any(), any()))
                .thenReturn(false);
        assertThatThrownBy(() -> service.updateText(MEMO_ID, IMAGE_ID, "新文字"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("图片不存在");
        verify(reindexer, never()).request(any());
    }

    @Test
    void retry_resetsOnlyFailedOrStuckAndQueuesRecognition() {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(view(true)));
        when(imageRepository.retryFailedOrStuckForDocument(eq(MEMO_ID), any(), any())).thenReturn(2);

        service(true).retry(MEMO_ID);

        verify(imageRepository).retryFailedOrStuckForDocument(eq(MEMO_ID), any(), any());
        verify(eventPublisher).publishEvent(any(MemoImageRecognitionRequestedEvent.class));
    }

    @Test
    void retry_whenSwitchOff_isNoOp() {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(view(true)));

        service(false).retry(MEMO_ID);

        verify(imageRepository, never()).retryFailedOrStuckForDocument(any(), any(), any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void retry_unknownMemo_returns404() {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service(true).retry(MEMO_ID))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("备忘不存在");
    }
}
