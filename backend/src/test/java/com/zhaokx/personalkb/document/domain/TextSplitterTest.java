package com.zhaokx.personalkb.document.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 12.5.1 TextSplitter：聚合到目标长度、超长二次切分、重叠、章节路径、
 * 不切断代理对、空输入。
 */
class TextSplitterTest {

    private final TextSplitter splitter = new TextSplitter(600, 1000, 80);

    @Test
    void split_emptyInput_returnsNoChunks() {
        assertThat(splitter.split(new ParsedDocument("", List.of()))).isEmpty();
        assertThat(splitter.splitPlainText("   ")).isEmpty();
        assertThat(splitter.splitPlainText(null)).isEmpty();
    }

    @Test
    void split_aggregatesParagraphsUpToTarget() {
        String paragraph = "段落内容。".repeat(20); // 100 chars
        List<ParsedBlock> blocks = List.of(
                new ParsedBlock(BlockType.PARAGRAPH, paragraph, 0),
                new ParsedBlock(BlockType.PARAGRAPH, paragraph, 0),
                new ParsedBlock(BlockType.PARAGRAPH, paragraph, 0),
                new ParsedBlock(BlockType.PARAGRAPH, paragraph, 0),
                new ParsedBlock(BlockType.PARAGRAPH, paragraph, 0),
                new ParsedBlock(BlockType.PARAGRAPH, paragraph, 0),
                new ParsedBlock(BlockType.PARAGRAPH, paragraph, 0));
        List<ChunkDraft> chunks = splitter.split(new ParsedDocument("", blocks));
        // 7 段各 100 字符 → 600 达到目标就落一块，之后重新聚合
        assertThat(chunks).hasSizeBetween(2, 4);
        chunks.forEach(chunk -> assertThat(chunk.content().length()).isLessThanOrEqualTo(1000));
    }

    @Test
    void split_oversizedParagraph_splitsBySentenceThenHardCut() {
        String longText = "第一句。".repeat(400); // 1600 chars, all sentence-bounded
        List<ChunkDraft> chunks = splitter.split(new ParsedDocument("",
                List.of(new ParsedBlock(BlockType.PARAGRAPH, longText, 0))));
        assertThat(chunks).hasSizeGreaterThanOrEqualTo(2);
        chunks.forEach(chunk -> assertThat(chunk.content().length()).isLessThanOrEqualTo(1000));
    }

    @Test
    void split_hardCutWithoutSentenceBoundariesKeepsOverlapAndSurrogates() {
        // 无句末标点的长 emoji+汉字串：硬切 + 80 重叠 + 不切断代理对
        String text = ("知识库内容" + "🙂") .repeat(160); // ~1920 chars
        List<ChunkDraft> chunks = splitter.split(new ParsedDocument("",
                List.of(new ParsedBlock(BlockType.PARAGRAPH, text, 0))));
        assertThat(chunks.size()).isGreaterThanOrEqualTo(2);
        for (ChunkDraft chunk : chunks) {
            String content = chunk.content();
            // 切片首尾都不停在代理对中间
            org.assertj.core.api.Assertions.assertThat(Character.isLowSurrogate(content.charAt(0))).isFalse();
            org.assertj.core.api.Assertions.assertThat(Character.isHighSurrogate(content.charAt(content.length() - 1))).isFalse();
            org.assertj.core.api.Assertions.assertThat(content.length()).isLessThanOrEqualTo(1000);
        }
    }

    @Test
    void split_headingPathFollowsNesting() {
        List<ParsedBlock> blocks = List.of(
                new ParsedBlock(BlockType.HEADING, "第一章", 1),
                new ParsedBlock(BlockType.PARAGRAPH, "第一节内容", 0),
                new ParsedBlock(BlockType.HEADING, "1.1 概述", 2),
                new ParsedBlock(BlockType.PARAGRAPH, "概述正文", 0),
                new ParsedBlock(BlockType.HEADING, "第二章", 1),
                new ParsedBlock(BlockType.PARAGRAPH, "第二节内容", 0));
        List<ChunkDraft> chunks = splitter.split(new ParsedDocument("", blocks));
        assertThat(chunks).extracting(ChunkDraft::headingPath).containsExactly(
                "第一章",
                "第一章 › 1.1 概述",
                "第二章");
        assertThat(chunks.get(0).content()).contains("第一章");
        assertThat(chunks.get(1).vectorizeText()).startsWith("第一章 › 1.1 概述\n");
    }

    @Test
    void splitPlainText_paragraphPerBlankLine() {
        List<ChunkDraft> chunks = splitter.splitPlainText("段落一第一行\n段落一第二行\n\n段落二");
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).contains("段落一第一行");
        assertThat(chunks.get(0).content()).contains("段落二");
    }

    @Test
    void constructor_rejectsInvalidParameters() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new TextSplitter(0, 1000, 80))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new TextSplitter(1200, 1000, 80))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new TextSplitter(600, 1000, 1000))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
