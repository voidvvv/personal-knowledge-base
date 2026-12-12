package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.domain.StorageException;
import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoImageRecognitionRequestedEvent;
import com.zhaokx.personalkb.memo.domain.MemoImageRecState;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 20.5 / 17.9 图片写侧与缩略图的单元行为：按条开关决定新图 PENDING/DISABLED、
 * 追加后通知重新向量化与识别队列、删后缩略图 404、缩略图只缩不放。
 */
class MemoImageServiceTest {

    private static final UUID MEMO_ID = UUID.randomUUID();
    private static final UUID CATEGORY_ID = UUID.randomUUID();
    private static final UUID IMAGE_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-12T03:00:00Z");

    private final MemoRepository memoRepository = mock(MemoRepository.class);
    private final MemoImageRepository imageRepository = mock(MemoImageRepository.class);
    private final FileStorage fileStorage = mock(FileStorage.class);
    private final MemoImageValidator validator = mock(MemoImageValidator.class);
    private final MemoReindexer reindexer = mock(MemoReindexer.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);

    @BeforeEach
    void storageHasSpace() {
        when(fileStorage.usableSpace()).thenReturn(Long.MAX_VALUE);
    }

    private MemoImageService service(Path dir) {
        return new MemoImageService(memoRepository, imageRepository, fileStorage, validator,
                new MemoProperties(4000, 10_485_760L, 9, 1_073_741_824L, true, 3, 30),
                reindexer, eventPublisher);
    }

    private static MemoView view(boolean recognitionEnabled) {
        return new MemoView(MEMO_ID, CATEGORY_ID, "备忘", "正文", NOW, NOW, 1, null,
                null, null, null, null, null, DocumentStatus.READY, null, null, 1,
                MemoOrganizeStatus.NONE, "[]", recognitionEnabled);
    }

    private static MemoImage image(MemoImageRecState state, String key) {
        return new MemoImage(IMAGE_ID, MEMO_ID, 1, key, "image/jpeg", 10L, state,
                "文字", false, null, 0, null, null, null, NOW, NOW);
    }

    @Test
    void append_withSwitchOff_storesDisabledAndDoesNotQueue(@TempDir Path dir) {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(view(false)));
        when(imageRepository.countByDocumentId(MEMO_ID)).thenReturn(0);
        when(validator.validate(any())).thenReturn(
                new MemoImageValidator.ValidatedImage("image/jpeg", "jpg", 10L));
        when(fileStorage.store(anyString(), any())).thenReturn(10L);

        service(dir).appendImages(MEMO_ID, List.of(new MemoImageService.NewMemoImage(new byte[] {1})));

        ArgumentCaptor<MemoImage> inserted = ArgumentCaptor.forClass(MemoImage.class);
        verify(imageRepository).insert(inserted.capture());
        assertThat(inserted.getValue().recState()).isEqualTo(MemoImageRecState.DISABLED);
        verify(eventPublisher, never()).publishEvent(any());
        verify(reindexer).request(MEMO_ID);
    }

    @Test
    void append_withSwitchOn_storesPendingAndQueuesRecognition(@TempDir Path dir) {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(view(true)));
        when(imageRepository.countByDocumentId(MEMO_ID)).thenReturn(0);
        when(validator.validate(any())).thenReturn(
                new MemoImageValidator.ValidatedImage("image/png", "png", 10L));
        when(fileStorage.store(anyString(), any())).thenReturn(10L);

        service(dir).appendImages(MEMO_ID, List.of(new MemoImageService.NewMemoImage(new byte[] {1})));

        ArgumentCaptor<MemoImage> inserted = ArgumentCaptor.forClass(MemoImage.class);
        verify(imageRepository).insert(inserted.capture());
        assertThat(inserted.getValue().recState()).isEqualTo(MemoImageRecState.PENDING);
        verify(eventPublisher).publishEvent(any(MemoImageRecognitionRequestedEvent.class));
        verify(reindexer).request(MEMO_ID);
    }

    @Test
    void thumbnail_deletedOrUnreadableImage_is404() {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(view(true)));
        when(imageRepository.findByImageId(MEMO_ID, IMAGE_ID))
                .thenReturn(Optional.of(image(MemoImageRecState.DONE, "missing.jpg")));
        when(fileStorage.read("missing.jpg")).thenThrow(new StorageException("not found"));

        assertThatThrownBy(() -> service(Path.of("target/test-uploads")).readThumbnail(MEMO_ID, IMAGE_ID))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void shrink_resizesLargeImageAndKeepsSmallOrUndecodableBytes() throws IOException {
        BufferedImage large = new BufferedImage(1000, 500, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(large, "png", output);
        var shrunk = MemoImageService.shrink(output.toByteArray(), "image/png");
        assertThat(shrunk.mimeType()).isEqualTo("image/jpeg");
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(shrunk.content()));
        assertThat(Math.max(decoded.getWidth(), decoded.getHeight()))
                .isLessThanOrEqualTo(MemoImageService.THUMBNAIL_MAX_EDGE);

        byte[] notAnImage = new byte[] {1, 2, 3};
        var unchanged = MemoImageService.shrink(notAnImage, "image/png");
        assertThat(unchanged.content()).isSameAs(notAnImage);
        assertThat(unchanged.mimeType()).isEqualTo("image/png");
    }

    @Test
    void listImages_existingMemo_returnsMetadata() {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(view(true)));
        when(imageRepository.findByDocumentId(MEMO_ID))
                .thenReturn(List.of(image(MemoImageRecState.DONE, "a.png")));

        var images = service(Path.of("target/test-uploads")).listImages(MEMO_ID);

        assertThat(images).hasSize(1);
        assertThat(images.getFirst().imageId()).isEqualTo(IMAGE_ID);
    }

    @Test
    void listImages_deletedMemo_is404() {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service(Path.of("target/test-uploads")).listImages(MEMO_ID))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("备忘不存在");
    }

    @Test
    void readThumbnail_existingImage_returnsBytes(@TempDir Path dir) {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(view(true)));
        when(imageRepository.findByImageId(MEMO_ID, IMAGE_ID))
                .thenReturn(Optional.of(image(MemoImageRecState.DONE, "ok.jpg")));
        when(fileStorage.read("ok.jpg")).thenReturn(new byte[] {9, 8, 7});

        var read = service(dir).readThumbnail(MEMO_ID, IMAGE_ID);

        assertThat(read.mimeType()).isEqualTo("image/jpeg");
        assertThat(read.content()).containsExactly(9, 8, 7);
        verify(fileStorage, never()).delete(eq("ok.jpg"));
    }
}
