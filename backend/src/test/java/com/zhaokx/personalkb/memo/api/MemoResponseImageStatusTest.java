package com.zhaokx.personalkb.memo.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 17.9.3 备忘一级识别状态由各张图片推出：NONE/DISABLED/PENDING/DONE/FAILED。
 */
class MemoResponseImageStatusTest {

    private static MemoImageResponse image(String state) {
        return new MemoImageResponse(UUID.randomUUID(), 1, "image/jpeg", 10L, state, null, false, null);
    }

    @Test
    void noImages_isNone() {
        assertThat(MemoResponse.imageRecognitionStatus(true, List.of())).isEqualTo("NONE");
    }

    @Test
    void switchOff_isDisabled() {
        assertThat(MemoResponse.imageRecognitionStatus(false, List.of(image("PENDING"))))
                .isEqualTo("DISABLED");
    }

    @Test
    void anyPendingOrProcessing_isPending() {
        assertThat(MemoResponse.imageRecognitionStatus(true,
                List.of(image("DONE"), image("PENDING")))).isEqualTo("PENDING");
        assertThat(MemoResponse.imageRecognitionStatus(true,
                List.of(image("PROCESSING")))).isEqualTo("PENDING");
    }

    @Test
    void failedWinsWhenNothingPending() {
        assertThat(MemoResponse.imageRecognitionStatus(true,
                List.of(image("DONE"), image("FAILED")))).isEqualTo("FAILED");
    }

    @Test
    void allDone_isDone_allDisabled_isDisabled() {
        assertThat(MemoResponse.imageRecognitionStatus(true, List.of(image("DONE"))))
                .isEqualTo("DONE");
        assertThat(MemoResponse.imageRecognitionStatus(true, List.of(image("DISABLED"))))
                .isEqualTo("DISABLED");
    }
}
