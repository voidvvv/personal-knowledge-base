package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.config.MemoProperties;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 17.12.1 单元：备忘对象的组装——标题取正文前 30 个字符（连续空白折叠）、
 * 正文校验、响应里 validity 现算。
 */
class MemoTitleAndResponseTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-10T08:00:00Z");

    @Test
    void title_takesFirst30Chars_andCollapsesWhitespace() {
        String longText = "a".repeat(50);
        assertThat(MemoTitle.of(longText)).hasSize(30);
        assertThat(MemoTitle.of("  联系人   换成\n李工  ")).isEqualTo("联系人 换成 李工");
        assertThat(MemoTitle.of("   ")).isEqualTo("图片备忘");
    }

    @Test
    void contentValidator_blankAndOverlongRejected() {
        MemoContentValidator validator = new MemoContentValidator(new MemoProperties(10, 10485760, 9, 1073741824));
        assertThatThrownBy(() -> validator.requireValidContent("   "))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("请求参数不合法");
        assertThat(validator.requireValidContent("  ok  ")).isEqualTo("ok");
        assertThatThrownBy(() -> validator.requireValidContent("1234567890123"))
                .isInstanceOf(ApiException.class);
    }

    /** 20.5：保存时正文和图片至少有一样；只有图片时正文存空串。 */
    @Test
    void contentValidatorForCreate_blankAllowedOnlyWithImages() {
        MemoContentValidator validator = new MemoContentValidator(new MemoProperties(10, 10485760, 9, 1073741824));
        assertThatThrownBy(() -> validator.requireValidContentForCreate("   ", false))
                .isInstanceOf(ApiException.class);
        assertThat(validator.requireValidContentForCreate("   ", true)).isEmpty();
        assertThat(validator.requireValidContentForCreate("  正文  ", true)).isEqualTo("正文");
        assertThatThrownBy(() -> validator.requireValidContentForCreate("1234567890123", true))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void response_validityComputedByOrder() {
        UUID id = UUID.randomUUID();
        Instant expired = NOW.minusSeconds(60);
        MemoView expiredView = new MemoView(id, UUID.randomUUID(), "备忘", "内容",
                NOW, NOW, 0, null, null, expired, null, null, null, null, null, null, 1, null, "[]");
        var expiredResponse = com.zhaokx.personalkb.memo.api.MemoResponse.from(expiredView, NOW,
                JSON.readTree("[]"), java.util.List.of());
        assertThat(expiredResponse.validity()).isEqualTo("EXPIRED");

        MemoView validView = new MemoView(id, UUID.randomUUID(), "备忘", "内容",
                NOW, NOW, 0, null, null, null, null, null, null, null, null, null, 1, null, "[]");
        var validResponse = com.zhaokx.personalkb.memo.api.MemoResponse.from(validView, NOW,
                JSON.readTree("[]"), java.util.List.of());
        assertThat(validResponse.validity()).isEqualTo("VALID");
        assertThat(validResponse.recordedAt()).isEqualTo(NOW);
        assertThat(validResponse.processingStatus()).isNull();
        assertThat(validResponse.images()).isEmpty();
    }
}
