package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.llm.VisionGateway;
import org.junit.jupiter.api.Test;

/**
 * 17.9.3 单张视觉调用受超时限制；成功返回整段文字，超时抛出可读异常。
 */
class MemoVisionClientTest {

    @Test
    void describe_returnsGatewayText() {
        MemoVisionClient client = new MemoVisionClient((image, mime) -> "图里有一张名片。\n文字：李工");
        assertThat(client.describe(new byte[] {1, 2}, "image/jpeg", 2))
                .isEqualTo("图里有一张名片。\n文字：李工");
    }

    @Test
    void describe_timeout_throws() {
        VisionGateway slow = (image, mime) -> {
            try {
                Thread.sleep(5_000L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return "太晚了";
        };
        MemoVisionClient client = new MemoVisionClient(slow);
        assertThatThrownBy(() -> client.describe(new byte[] {1}, "image/png", 1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("超时");
    }
}
