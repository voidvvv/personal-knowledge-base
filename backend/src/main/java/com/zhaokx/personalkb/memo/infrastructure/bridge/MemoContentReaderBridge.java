package com.zhaokx.personalkb.memo.infrastructure.bridge;

import com.zhaokx.personalkb.document.domain.MemoContentReader;
import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoImageRecState;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 20.2: MemoContentReader SPI bridge (memo side).
 *
 * <p>17.9.2 送去向量化的合成文字（里程碑六）：
 * <pre>
 * {正文}
 * 【图片内容（AI 识别，可能有错）】
 * {第一张图片的文字}
 * {第二张图片的文字}
 * </pre>
 * 只有按条识别开关开着、图片状态是 DONE 且文字非空时才拼进去；按 seq 升序。
 * 正文与图片文字都空时返回空串，由入库管线按「纯图片备忘」置完成、不写切片。
 * 识别文字只写进切片/检索文本，不覆盖 kb_memo.content（用户正文）。
 *
 * <p>Also exposes memo image storage keys to the force-delete cleanup chain (17.10 第 20 行 / 20.5).
 */
@Component
public class MemoContentReaderBridge implements MemoContentReader {

    static final String IMAGE_HEADER = "【图片内容（AI 识别，可能有错）】";

    private final JdbcClient jdbcClient;
    private final MemoImageRepository memoImageRepository;

    public MemoContentReaderBridge(JdbcClient jdbcClient, MemoImageRepository memoImageRepository) {
        this.jdbcClient = jdbcClient;
        this.memoImageRepository = memoImageRepository;
    }

    @Override
    public Optional<String> contentFor(UUID documentId) {
        Optional<MemoRow> row = jdbcClient.sql("""
                        SELECT content, image_recognition_enabled FROM kb_memo WHERE document_id = :id
                        """)
                .param("id", documentId)
                .query((rs, rowNum) -> new MemoRow(rs.getString("content"),
                        rs.getBoolean("image_recognition_enabled")))
                .optional();
        if (row.isEmpty()) {
            return Optional.empty();
        }
        MemoRow memo = row.get();
        if (!memo.imageRecognitionEnabled()) {
            // 17.9.3：按条关闭以后，已识别的文字保留在图片行上但不参与合成/检索。
            return Optional.of(memo.content() == null ? "" : memo.content());
        }
        return Optional.of(compose(memo.content(), memoImageRepository.findByDocumentId(documentId)));
    }

    /**
     * 17.9.2 的纯合成：正文 + 标题行 + 按 seq 的 DONE 图片文字。
     * 只有 DONE 且文字非空的图片参与；正文与图片文字都空时返回空串（不写切片）。
     */
    static String compose(String content, List<MemoImage> images) {
        StringBuilder text = new StringBuilder(content == null ? "" : content);
        List<String> imageTexts = images.stream()
                .filter(image -> image.recState() == MemoImageRecState.DONE)
                .map(MemoImage::recText)
                .filter(value -> value != null && !value.isBlank())
                .toList();
        if (imageTexts.isEmpty()) {
            return text.toString();
        }
        if (!text.isEmpty()) {
            text.append('\n');
        }
        text.append(IMAGE_HEADER);
        for (String imageText : imageTexts) {
            text.append('\n').append(imageText);
        }
        return text.toString();
    }

    @Override
    public List<String> imageStorageKeysFor(UUID documentId) {
        return memoImageRepository.findByDocumentId(documentId).stream()
                .map(MemoImage::storageKey)
                .toList();
    }

    /** kb_memo 的正文与按条识别开关。 */
    private record MemoRow(String content, boolean imageRecognitionEnabled) {
    }
}
