package com.zhaokx.personalkb.wiki;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.wiki.WikiTypes.Block;
import com.zhaokx.personalkb.wiki.WikiTypes.Citation;
import com.zhaokx.personalkb.wiki.WikiTypes.Draft;
import com.zhaokx.personalkb.wiki.WikiTypes.PageType;
import com.zhaokx.personalkb.wiki.WikiTypes.Source;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WikiValidationTest {

    @Test
    void evidenceRequiresExactTextAndReportsUnicodeOffset() {
        UUID chunk = UUID.randomUUID();
        Source source = new Source(chunk, UUID.randomUUID(), 8, 2, "标题", "文档", "🧭章内准确引句");
        Draft draft = new Draft("标题", PageType.GUIDE, "界面", List.of("ＡＢＣ"),
                List.of(new Block("文字 [[另一页|名称]]", List.of(new Citation(chunk, "准确引句")))), List.of());
        assertThat(WikiValidation.normalize(draft).aliases()).containsExactly("abc");
        assertThat(WikiValidation.links(WikiValidation.markdown(draft))).containsExactly("另一页");
        assertThat(WikiValidation.evidence(draft, Map.of(chunk, source))).singleElement()
                .satisfies(evidence -> assertThat(evidence.quoteStart()).isEqualTo(3));
        assertThatThrownBy(() -> WikiValidation.evidence(draft, Map.of())).isInstanceOf(ApiException.class);
    }

    @Test
    void lineDiffPreservesContext() {
        assertThat(WikiDiff.compare("开头\n旧内容\n结尾", "开头\n新内容\n结尾"))
                .extracting(WikiTypes.DiffLine::kind).containsExactly("CONTEXT", "REMOVED", "ADDED", "CONTEXT");
    }
}
