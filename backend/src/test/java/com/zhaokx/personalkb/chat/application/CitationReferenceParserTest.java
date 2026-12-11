package com.zhaokx.personalkb.chat.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** docs/05 §3：编号引用范围校验，区分回答里实际引用的编号与召回资料。 */
class CitationReferenceParserTest {

    @Test
    void keepsOnlyRanksWithinRecalledSources() {
        assertThat(CitationReferenceParser.referencedRanks("答案[1]，补充[3]。", 3))
                .containsExactly(1, 3);
        // 越界、0、重复、非数字写法都不算实际引用
        assertThat(CitationReferenceParser.referencedRanks("答案[4][0][2][2][x]", 3))
                .containsExactly(2);
    }

    @Test
    void noSourcesMeansNoReferencedRanks() {
        assertThat(CitationReferenceParser.referencedRanks("答案[1]", 0)).isEmpty();
        assertThat(CitationReferenceParser.referencedRanks(null, 3)).isEmpty();
        assertThat(CitationReferenceParser.referencedRanks("没有编号", 3)).isEmpty();
    }

    @Test
    void isReferenced_checksRankRange() {
        assertThat(CitationReferenceParser.isReferenced("引用[2]", 2, 3)).isTrue();
        assertThat(CitationReferenceParser.isReferenced("引用[4]", 4, 3)).isFalse();
    }
}
