package com.zhaokx.personalkb.memo.infrastructure.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoImageRecState;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 17.9.2 合成文字的纯函数：正文 + AI 标题 + 按 seq 的 DONE 图片文字；
 * 失败、识别中、关闭的图片不参与；正文和图片文字都空时为空串（不写切片）。
 */
class MemoContentReaderBridgeTest {

    private static MemoImage image(int seq, MemoImageRecState state, String text) {
        return new MemoImage(UUID.randomUUID(), UUID.randomUUID(), seq,
                UUID.randomUUID() + ".jpg", "image/jpeg", 100L, state, text, false, null,
                0, null, null, null, null, null);
    }

    @Test
    void compose_appendsDoneImageTextsInOrderAfterBody() {
        String composed = MemoContentReaderBridge.compose("周一去看房。",
                List.of(image(1, MemoImageRecState.DONE, "地址：建国路 8 号"),
                        image(2, MemoImageRecState.DONE, "电话 13800000000")));
        assertThat(composed).isEqualTo("周一去看房。\n"
                + "【图片内容（AI 识别，可能有错）】\n"
                + "地址：建国路 8 号\n"
                + "电话 13800000000");
    }

    @Test
    void compose_skipsFailedPendingProcessingDisabledAndBlankTexts() {
        String composed = MemoContentReaderBridge.compose("正文",
                List.of(image(1, MemoImageRecState.FAILED, "失败的文字"),
                        image(2, MemoImageRecState.PENDING, "还没识别"),
                        image(3, MemoImageRecState.PROCESSING, "识别中"),
                        image(4, MemoImageRecState.DISABLED, "开关关着"),
                        image(5, MemoImageRecState.DONE, "  "),
                        image(6, MemoImageRecState.DONE, "有效文字")));
        assertThat(composed).isEqualTo("正文\n【图片内容（AI 识别，可能有错）】\n有效文字");
    }

    @Test
    void compose_emptyBodyAndNoImageText_isEmpty() {
        assertThat(MemoContentReaderBridge.compose("", List.of())).isEmpty();
        assertThat(MemoContentReaderBridge.compose(null,
                List.of(image(1, MemoImageRecState.FAILED, null)))).isEmpty();
    }

    @Test
    void compose_imageOnlyMemo_hasHeaderAndText() {
        assertThat(MemoContentReaderBridge.compose("",
                List.of(image(1, MemoImageRecState.DONE, "名片：李工"))))
                .isEqualTo("【图片内容（AI 识别，可能有错）】\n名片：李工");
    }
}
