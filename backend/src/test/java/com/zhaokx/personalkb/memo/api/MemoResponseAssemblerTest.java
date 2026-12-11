package com.zhaokx.personalkb.memo.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.memo.application.MemoImageService;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 17.8.3 响应装配：suggestions 按数组返回、取代项带目标正文前 30 字（目标删除时为空）。
 * 不连库，目标是目标正文的当下解析在 assembler 这一层。
 */
class MemoResponseAssemblerTest {

    private static final UUID MEMO_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CATEGORY_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID TARGET_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");

    private MemoImageService imageService;
    private MemoOrganizeRepository organizeRepository;
    private MemoResponseAssembler assembler;

    @BeforeEach
    void setUp() {
        imageService = mock(MemoImageService.class);
        organizeRepository = mock(MemoOrganizeRepository.class);
        assembler = new MemoResponseAssembler(imageService, organizeRepository,
                new com.zhaokx.personalkb.common.config.MemoVisionProperties(
                        true, "glm-4.1v-thinking-flash", 60, 300, 300_000L, false, 24,
                        86_400_000L, 600_000L));
        when(imageService.imagesOf(any())).thenReturn(List.of());
        when(imageService.imagesOfDocuments(any())).thenReturn(Map.of());
    }

    private MemoView view(String suggestions) {
        return view(MEMO_ID, suggestions);
    }

    private MemoView view(UUID id, String suggestions) {
        return new MemoView(id, CATEGORY_ID, "备忘", "正文", Instant.parse("2026-12-10T03:30:00Z"),
                Instant.parse("2026-12-10T03:30:00Z"), 1, MemoKind.FACT, null, null, null, null, null,
                DocumentStatus.READY, null, null, 1, MemoOrganizeStatus.SUCCEEDED, suggestions, true);
    }

    @Test
    void supersedeTargetPreviewComesFromCurrentContent() {
        when(organizeRepository.findContents(Set.of(TARGET_ID)))
                .thenReturn(Map.of(TARGET_ID, "字".repeat(40)));
        MemoResponse response = assembler.toResponse(view("""
                [{"type":"kind","state":"PENDING","value":"FACT"},
                 {"type":"validity","state":"PENDING","validUntil":"2026-12-31T15:59:59Z","evidence":"月底停用"},
                 {"type":"supersede","state":"PENDING","targetMemoId":"%s","reason":"同一个人",
                  "targetPreview":"旧预览"}]
                """.formatted(TARGET_ID)));

        assertThat(response.suggestions().isArray()).isTrue();
        assertThat(response.suggestions().size()).isEqualTo(3);
        assertThat(response.suggestions().get(2).path("targetPreview").asString()).isEqualTo("字".repeat(30));
    }

    @Test
    void targetPreviewTruncatesAtThirtyCharsForLongMemoContent() {
        // 与集成用例同一条 32 字正文：期望值用测试自己的 substring，不调用产品 previewOf。
        String content = "供应商 A 的联系人换成李工了，月底前给答复 #generate";
        assertThat(content.length()).isGreaterThan(30);
        when(organizeRepository.findContents(Set.of(TARGET_ID))).thenReturn(Map.of(TARGET_ID, content));
        MemoResponse response = assembler.toResponse(view("""
                [{"type":"supersede","state":"PENDING","targetMemoId":"%s","reason":"同一个人"}]
                """.formatted(TARGET_ID)));

        String preview = response.suggestions().get(0).path("targetPreview").asString();
        assertThat(preview).isEqualTo(content.substring(0, 30));
        assertThat(preview.length()).isEqualTo(30);
    }

    @Test
    void deletedTargetPreviewIsEmpty() {
        when(organizeRepository.findContents(Set.of(TARGET_ID))).thenReturn(Map.of());
        MemoResponse response = assembler.toResponse(view("""
                [{"type":"supersede","state":"PENDING","targetMemoId":"%s","reason":"同一个人"}]
                """.formatted(TARGET_ID)));

        assertThat(response.suggestions().get(0).path("targetPreview").asString()).isEmpty();
    }

    @Test
    void blankOrBrokenStoredJsonStaysArray() {
        assertThat(assembler.toResponse(view(null)).suggestions().isArray()).isTrue();
        assertThat(assembler.toResponse(view("[]")).suggestions().size()).isZero();
        assertThat(assembler.toResponse(view("not-json")).suggestions().isArray()).isTrue();
        assertThat(assembler.toResponse(view("not-json")).suggestions().size()).isZero();
    }

    @Test
    void listResponsesResolveTargetsInOneBatch() {
        UUID secondId = UUID.fromString("44444444-4444-4444-8444-444444444444");
        when(organizeRepository.findContents(any())).thenReturn(Map.of(TARGET_ID, "候选正文"));
        List<MemoResponse> responses = assembler.toListResponses(List.of(
                view("""
                        [{"type":"supersede","state":"PENDING","targetMemoId":"%s","reason":"同一个人"}]
                        """.formatted(TARGET_ID)),
                view(secondId, "[]")));

        assertThat(responses).hasSize(2);
        assertThat(responses.get(0).suggestions().get(0).path("targetPreview").asString())
                .isEqualTo("候选正文");
        assertThat(responses.get(1).suggestions().size()).isZero();
    }
}
