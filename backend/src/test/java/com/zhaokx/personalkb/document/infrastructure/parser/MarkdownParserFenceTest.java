package com.zhaokx.personalkb.document.infrastructure.parser;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.document.domain.BlockType;
import com.zhaokx.personalkb.document.domain.ParsedBlock;
import com.zhaokx.personalkb.document.domain.ParsedDocument;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * B8（M2 评审）：围栏判定用 lookingAt()，只认行首围栏标记；关闭围栏要求围栏独占一行。
 * 行内出现 ``` 的普通段落不切换围栏状态；围栏行后带信息串（```java）开启围栏但不在围栏内关闭。
 */
class MarkdownParserFenceTest {

    private final MarkdownParser parser = new MarkdownParser();

    private List<BlockType> types(String text) throws Exception {
        ParsedDocument parsed = parser.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        return parsed.blocks().stream().map(ParsedBlock::type).toList();
    }

    @Test
    void inlineBackticks_doNotToggleFence() throws Exception {
        // 行内 ``` 不切换围栏：两行都保持普通段落
        assertThat(types("见 ``` 代码 示例\n这一段是普通段落\n"))
                .containsExactly(BlockType.PARAGRAPH, BlockType.PARAGRAPH);
    }

    @Test
    void fenceWithLanguage_opensAndAloneMarkerCloses() throws Exception {
        // ```java 开启围栏；独占一行的 ``` 关闭；其后恢复段落
        assertThat(types("```java\ncode line\n```\n普通段落\n")).containsExactly(
                BlockType.CODE_BLOCK, BlockType.CODE_BLOCK, BlockType.CODE_BLOCK, BlockType.PARAGRAPH);
    }

    @Test
    void markerWithTrailingText_insideFenceDoesNotClose() throws Exception {
        // 围栏内 "``` 文字" 不是独占一行 → 不关闭，后续行仍是代码
        assertThat(types("```\ncode\n``` 文字\n还是代码")).containsExactly(
                BlockType.CODE_BLOCK, BlockType.CODE_BLOCK, BlockType.CODE_BLOCK, BlockType.CODE_BLOCK);
    }

    @Test
    void inlineBacktickLine_betweenFences_staysInsideFence() throws Exception {
        // 围栏内的"行内反引号文字"不关闭围栏，直到独占一行的关闭围栏
        assertThat(types("```\ncode\n文字 ``` 文字\nmore\n```\n段落\n")).containsExactly(
                BlockType.CODE_BLOCK, BlockType.CODE_BLOCK, BlockType.CODE_BLOCK, BlockType.CODE_BLOCK,
                BlockType.CODE_BLOCK, BlockType.PARAGRAPH);
    }
}
