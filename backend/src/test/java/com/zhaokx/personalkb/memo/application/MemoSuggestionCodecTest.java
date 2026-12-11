package com.zhaokx.personalkb.memo.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoSuggestion;
import com.zhaokx.personalkb.memo.domain.MemoSuggestionState;
import com.zhaokx.personalkb.memo.domain.MemoSuggestionType;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 17.8.2 模型输出逐项校验与 organize_suggestions 存取的单元测试（不连库）。
 */
class MemoSuggestionCodecTest {

    private static final UUID SELF = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID TARGET = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID OTHER = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final String CONTENT = "旧号码月底停用，新号码 13800000000；验证码七天有效。";
    private static final Instant RECORDED_AT = Instant.parse("2026-12-10T03:30:00Z");

    private static Map<UUID, String> candidates(String content) {
        Map<UUID, String> map = new LinkedHashMap<>();
        map.put(TARGET, content);
        return map;
    }

    private static MemoSuggestionCodec.Output parse(String json) {
        return MemoSuggestionCodec.parseModelOutput(json, SELF, candidates("旧的联系人还是李工，号码待确认"),
                RECORDED_AT, CONTENT);
    }

    @Test
    void parsesAllThreeValidItems() {
        var output = parse("""
                {"kind":"FACT",
                 "validity":{"validUntil":"2026-12-31","validFrom":"2026-12-11","evidence":"旧号码月底停用"},
                 "supersede":{"targetMemoId":"%s","reason":"写的是同一个联系人"}}
                """.formatted(TARGET));
        assertThat(output.wholeValid()).isTrue();
        assertThat(output.suggestions()).hasSize(3);

        MemoSuggestion kind = output.suggestions().get(0);
        assertThat(kind.type()).isEqualTo(MemoSuggestionType.KIND);
        assertThat(kind.kind()).isEqualTo(MemoKind.FACT);
        assertThat(kind.state()).isEqualTo(MemoSuggestionState.PENDING);

        MemoSuggestion validity = output.suggestions().get(1);
        assertThat(validity.type()).isEqualTo(MemoSuggestionType.VALIDITY);
        // 只给日期：有效期至当天 23:59:59 北京时间 = 世界时 15:59:59
        assertThat(validity.validUntil()).isEqualTo(Instant.parse("2026-12-31T15:59:59Z"));
        assertThat(validity.validFrom()).isEqualTo(Instant.parse("2026-12-10T16:00:00Z"));
        assertThat(validity.evidence()).isEqualTo("旧号码月底停用");

        MemoSuggestion supersede = output.suggestions().get(2);
        assertThat(supersede.type()).isEqualTo(MemoSuggestionType.SUPERSEDE);
        assertThat(supersede.targetMemoId()).isEqualTo(TARGET);
        assertThat(supersede.targetPreview()).isEqualTo("旧的联系人还是李工，号码待确认");
        assertThat(supersede.reason()).isEqualTo("写的是同一个联系人");
    }

    @Test
    void allNullsAreValidButEmpty() {
        var output = parse("{\"kind\":null,\"validity\":null,\"supersede\":null}");
        assertThat(output.wholeValid()).isTrue();
        assertThat(output.suggestions()).isEmpty();
    }

    @Test
    void invalidKindIsDroppedButOtherItemsStay() {
        var output = parse("""
                {"kind":"WEEKLY","validity":{"validUntil":"2026-12-31","evidence":"月底停用"}}
                """);
        assertThat(output.wholeValid()).isTrue();
        assertThat(output.suggestions()).extracting(MemoSuggestion::type)
                .containsExactly(MemoSuggestionType.VALIDITY);
    }

    @Test
    void malformedNonexistentOrImpossibleDatesAreDropped() {
        assertThat(parse("""
                {"validity":{"validUntil":"2026/12/31","evidence":"月底停用"}}
                """).suggestions()).isEmpty();
        assertThat(parse("""
                {"validity":{"validUntil":"2026-02-30","evidence":"月底停用"}}
                """).suggestions()).isEmpty();
        // 生效时间不早于有效期至 → 丢
        assertThat(parse("""
                {"validity":{"validFrom":"2026-12-31","validUntil":"2026-12-20","evidence":"月底停用"}}
                """).suggestions()).isEmpty();
        // 有效期至早于记录时间（2026-12-10） → 丢
        assertThat(parse("""
                {"validity":{"validUntil":"2026-12-01","evidence":"月底停用"}}
                """).suggestions()).isEmpty();
    }

    @Test
    void evidenceMustBeNonBlankSubstringOfMemoBody() {
        // 编造的原文
        assertThat(parse("""
                {"validity":{"validUntil":"2026-12-31","evidence":"模型自己编的期限原文"}}
                """).suggestions()).isEmpty();
        // 空白证据
        assertThat(parse("""
                {"validity":{"validUntil":"2026-12-31","evidence":"   "}}
                """).suggestions()).isEmpty();
        // 真实原文子串通过
        assertThat(parse("""
                {"validity":{"validUntil":"2026-12-31","evidence":"验证码七天有效"}}
                """).suggestions()).hasSize(1);
    }

    @Test
    void supersedeTargetMustBeInCandidatesAndNotSelf() {
        assertThat(parse("""
                {"supersede":{"targetMemoId":"%s","reason":"凭空指定"}}
                """.formatted(OTHER)).suggestions()).isEmpty();
        assertThat(parse("""
                {"supersede":{"targetMemoId":"%s","reason":"不能是自己"}}
                """.formatted(SELF)).suggestions()).isEmpty();
        // 不是合法 UUID
        assertThat(parse("""
                {"supersede":{"targetMemoId":"一号候选","reason":"编号写错"}}
                """).suggestions()).isEmpty();
    }

    @Test
    void wholeOutputThatIsNotJsonObjectIsInvalid() {
        assertThat(parse("[]").wholeValid()).isFalse();
        assertThat(parse("not json at all").wholeValid()).isFalse();
        assertThat(parse("null").wholeValid()).isFalse();
        // 真实模型偶发把 JSON 包进最外层代码围栏：剥一层后按对象解析
        var fenced = parse("""
                ```json
                {"kind":"EVENT"}
                ```
                """);
        assertThat(fenced.wholeValid()).isTrue();
        assertThat(fenced.suggestions()).extracting(MemoSuggestion::kind).containsExactly(MemoKind.EVENT);
    }

    @Test
    void storedJsonRoundTripsAndKeepsAdoptedState() {
        List<MemoSuggestion> suggestions = List.of(
                MemoSuggestion.kind(MemoKind.TEMPORARY),
                MemoSuggestion.validity(Instant.parse("2026-12-10T16:00:00Z"),
                        Instant.parse("2026-12-31T15:59:59Z"), "验证码七天有效"),
                MemoSuggestion.supersede(TARGET, "同一个联系人", "旧的联系人还是李工"));
        String json = MemoSuggestionCodec.serialize(suggestions);
        List<MemoSuggestion> parsed = MemoSuggestionCodec.deserialize(json);
        assertThat(parsed).hasSize(3);
        assertThat(parsed.get(0).kind()).isEqualTo(MemoKind.TEMPORARY);
        assertThat(parsed.get(1).validUntil()).isEqualTo(Instant.parse("2026-12-31T15:59:59Z"));
        assertThat(parsed.get(2).targetMemoId()).isEqualTo(TARGET);

        List<MemoSuggestion> adopted = List.of(parsed.get(0).withState(MemoSuggestionState.ADOPTED));
        var roundTripped = MemoSuggestionCodec.deserialize(MemoSuggestionCodec.serialize(adopted));
        assertThat(roundTripped.get(0).state()).isEqualTo(MemoSuggestionState.ADOPTED);
    }

    @Test
    void brokenOrMissingStoredJsonBecomesEmptyArray() {
        assertThat(MemoSuggestionCodec.deserialize(null)).isEmpty();
        assertThat(MemoSuggestionCodec.deserialize("")).isEmpty();
        assertThat(MemoSuggestionCodec.deserialize("not-json")).isEmpty();
        assertThat(MemoSuggestionCodec.deserialize("{}")).isEmpty();
        // 未知 type 的项跳过，合法项保留
        assertThat(MemoSuggestionCodec.deserialize("""
                [{"type":"unknown","state":"PENDING"},{"type":"kind","state":"PENDING","value":"FACT"}]
                """)).hasSize(1);
    }

    @Test
    void targetPreviewTakesFirstThirtyCharacters() {
        assertThat(MemoSuggestion.previewOf("字".repeat(40))).isEqualTo("字".repeat(30));
        assertThat(MemoSuggestion.previewOf(null)).isEmpty();
    }
}
