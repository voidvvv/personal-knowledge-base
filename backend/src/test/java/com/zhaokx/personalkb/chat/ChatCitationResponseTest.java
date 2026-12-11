package com.zhaokx.personalkb.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.chat.api.ChatCitationResponse;
import com.zhaokx.personalkb.chat.domain.ChatCitation;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 17.2.4 引用响应组装：新引用带 sourceType/recordedAt；老引用两列为空（17.2.4：界面按文档处理）。
 * 只加字段不改不删（17.13.1）。
 */
class ChatCitationResponseTest {

    @Test
    void from_newCitation_carriesSourceTypeAndRecordedAt() {
        Instant recordedAt = Instant.parse("2026-12-01T00:30:00Z");
        ChatCitation citation = new ChatCitation(UUID.randomUUID(), 1, UUID.randomUUID(),
                UUID.randomUUID(), "供应商联系人", "备忘库", 0, "联系人换成李工了", 0.9f, "MEMO", recordedAt);
        ChatCitationResponse response = ChatCitationResponse.from(citation, true);
        assertThat(response.sourceType()).isEqualTo("MEMO");
        assertThat(response.recordedAt()).isEqualTo(recordedAt);
        assertThat(response.documentTitle()).isEqualTo("供应商联系人");
    }

    @Test
    void from_legacyCitation_bothNewFieldsNull() {
        ChatCitation citation = new ChatCitation(UUID.randomUUID(), 1, UUID.randomUUID(),
                UUID.randomUUID(), "入职指南", "默认知识库", 0, "入职材料清单", 0.8f, null, null);
        ChatCitationResponse response = ChatCitationResponse.from(citation, true);
        assertThat(response.sourceType()).isNull();
        assertThat(response.recordedAt()).isNull();
        assertThat(response.rank()).isEqualTo(1);
    }
}
