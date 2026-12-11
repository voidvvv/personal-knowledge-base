package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import com.zhaokx.personalkb.memo.domain.MemoRepository;
import com.zhaokx.personalkb.memo.domain.MemoView;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 17.8.4 采纳/忽略的语义与错误码（mock 仓储/写侧，不连库）：
 * 每项只处理一次、type 不存在 404、已处理 409、采纳取代按当下数据核对并复用现有 supersede 方向。
 */
class MemoSuggestionServiceTest {

    private static final UUID MEMO_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CATEGORY_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID TARGET_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");

    private MemoRepository memoRepository;
    private MemoOrganizeRepository organizeRepository;
    private MemoService memoService;
    private MemoSuggestionService service;

    @BeforeEach
    void setUp() {
        memoRepository = mock(MemoRepository.class);
        organizeRepository = mock(MemoOrganizeRepository.class);
        memoService = mock(MemoService.class);
        service = new MemoSuggestionService(memoRepository, organizeRepository, memoService);
        when(memoService.updateKind(any(), any())).thenReturn(view("[]"));
    }

    private MemoView view(String suggestions) {
        return new MemoView(MEMO_ID, CATEGORY_ID, "备忘", "正文", Instant.parse("2026-12-10T03:30:00Z"),
                Instant.parse("2026-12-10T03:30:00Z"), 1, MemoKind.FACT, null, null, null, null, null,
                DocumentStatus.READY, null, null, 1, MemoOrganizeStatus.SUCCEEDED, suggestions, true);
    }

    private void resolve(MemoView memoView) {
        when(memoRepository.findViewByDocumentId(MEMO_ID)).thenReturn(Optional.of(memoView));
    }

    @Test
    void adoptKindUpdatesOnlyKindAndMarksAdopted() {
        resolve(view("""
                [{"type":"kind","state":"PENDING","value":"EVENT"}]
                """));
        service.adopt(MEMO_ID, "kind");

        verify(memoService).updateKind(MEMO_ID, MemoKind.EVENT);
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(organizeRepository).updateSuggestions(eq(MEMO_ID), json.capture(), any());
        assertThat(json.getValue()).contains("\"state\":\"ADOPTED\"");
    }

    @Test
    void adoptValidityReusesExistingValidityWrite() {
        resolve(view("""
                [{"type":"validity","state":"PENDING","validUntil":"2026-12-31T15:59:59Z",
                  "evidence":"月底停用"}]
                """));
        service.adopt(MEMO_ID, "validity");

        verify(memoService).updateValidity(MEMO_ID, null, Instant.parse("2026-12-31T15:59:59Z"));
    }

    @Test
    void adoptSupersedeUsesTargetAsOldCurrentAsNew() {
        resolve(view("""
                [{"type":"supersede","state":"PENDING","targetMemoId":"%s","reason":"同一个人"}]
                """.formatted(TARGET_ID)));
        when(memoRepository.findViewByDocumentId(TARGET_ID)).thenReturn(Optional.of(view("[]")));

        service.adopt(MEMO_ID, "supersede");

        // 方向不能反：target 旧、current 新
        verify(memoService).supersede(TARGET_ID, MEMO_ID);
    }

    @Test
    void adoptSupersedeRejectsDeletedOrAlreadySupersededTarget() {
        resolve(view("""
                [{"type":"supersede","state":"PENDING","targetMemoId":"%s","reason":"同一个人"}]
                """.formatted(TARGET_ID)));
        when(memoRepository.findViewByDocumentId(TARGET_ID)).thenReturn(Optional.empty());
        assertConflict(() -> service.adopt(MEMO_ID, "supersede"));

        MemoView supersededTarget = new MemoView(MEMO_ID, CATEGORY_ID, "备忘", "旧", Instant.now(),
                Instant.now(), 1, null, null, null, null, MEMO_ID, Instant.now(),
                DocumentStatus.READY, null, null, 1, MemoOrganizeStatus.NONE, "[]", true);
        when(memoRepository.findViewByDocumentId(TARGET_ID)).thenReturn(Optional.of(supersededTarget));
        assertConflict(() -> service.adopt(MEMO_ID, "supersede"));
        verify(memoService, never()).supersede(any(), any());
    }

    @Test
    void alreadyAdoptedOrIgnoredIsConflictAndUnknownTypeIsNotFound() {
        resolve(view("""
                [{"type":"kind","state":"ADOPTED","value":"FACT"}]
                """));
        assertThatThrownBy(() -> service.adopt(MEMO_ID, "kind"))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MEMO_SUGGESTION_CONFLICT));
        assertThatThrownBy(() -> service.ignore(MEMO_ID, "kind"))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MEMO_SUGGESTION_CONFLICT));
        assertThatThrownBy(() -> service.ignore(MEMO_ID, "weekly"))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        resolve(view("""
                [{"type":"kind","state":"PENDING","value":"FACT"}]
                """));
        assertThatThrownBy(() -> service.ignore(MEMO_ID, "validity"))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void ignoreOnlyMarksTheItemIgnored() {
        resolve(view("""
                [{"type":"kind","state":"PENDING","value":"FACT"},
                 {"type":"validity","state":"PENDING","validUntil":"2026-12-31T15:59:59Z","evidence":"月底停用"}]
                """));
        service.ignore(MEMO_ID, "validity");

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(organizeRepository).updateSuggestions(eq(MEMO_ID), json.capture(), any());
        assertThat(json.getValue()).contains("\"type\":\"kind\",\"state\":\"PENDING\"");
        assertThat(json.getValue()).contains("\"type\":\"validity\",\"state\":\"IGNORED\"");
        verify(memoService, never()).updateKind(any(), any());
        verify(memoService, never()).updateValidity(any(), any(), any());
        verify(memoService, never()).supersede(any(), any());
    }

    private static void assertConflict(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MEMO_SUPERSEDE_CONFLICT));
    }
}
