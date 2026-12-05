package com.zhaokx.personalkb.document.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * 3.5 切片器：把 ParsedDocument 按自然边界（标题、段落、表格行、代码块）聚合成
 * 目标长度（默认 600 字符）的切片；单切片上限 1000 字符，超长段落按句末标点、
 * 换行二次切分，仍超长才按字符硬切（不切断代理对），硬切的相邻片段间保留 80 字符重叠。
 * 章节路径形如"第 2 章 › 2.1 概述"，随标题层级维护，最长 1000 字符。
 */
public final class TextSplitter {

    public static final String HEADING_PATH_SEPARATOR = " › ";
    public static final int HEADING_PATH_MAX_CHARS = 1000;

    private final int targetChars;
    private final int maxChars;
    private final int overlapChars;

    public TextSplitter(int targetChars, int maxChars, int overlapChars) {
        if (targetChars < 1 || maxChars < targetChars || overlapChars < 0 || overlapChars >= maxChars) {
            throw new IllegalArgumentException("切片参数不合法: target=" + targetChars
                    + ", max=" + maxChars + ", overlap=" + overlapChars);
        }
        this.targetChars = targetChars;
        this.maxChars = maxChars;
        this.overlapChars = overlapChars;
    }

    /** 纯文本分段入口（无章节结构）：按空行切成段落后走同一聚合逻辑。 */
    public List<ChunkDraft> splitPlainText(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<ParsedBlock> blocks = new ArrayList<>();
        for (String paragraph : text.split("\\R\\s*\\R+")) {
            if (!paragraph.isBlank()) {
                blocks.add(new ParsedBlock(BlockType.PARAGRAPH, paragraph.strip(), 0));
            }
        }
        return split(new ParsedDocument("", blocks));
    }

    public List<ChunkDraft> split(ParsedDocument document) {
        List<ChunkDraft> result = new ArrayList<>();
        List<String> headingStack = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        String bufferPath = null;
        for (ParsedBlock block : document.blocks()) {
            if (block.type() == BlockType.HEADING) {
                if (!buffer.isEmpty()) {
                    result.add(new ChunkDraft(bufferPath, buffer.toString()));
                    buffer.setLength(0);
                }
                updateHeadingStack(headingStack, block);
                bufferPath = headingPathOf(headingStack);
                buffer.append(block.text());
                continue;
            }
            String blockText = block.text();
            if (blockText.isEmpty()) {
                continue;
            }
            if (bufferPath == null) {
                bufferPath = headingPathOf(headingStack);
            }
            appendBlock(result, buffer, bufferPath, blockText);
        }
        if (!buffer.isEmpty()) {
            result.add(new ChunkDraft(bufferPath, buffer.toString()));
        }
        return List.copyOf(result);
    }

    private void appendBlock(List<ChunkDraft> result, StringBuilder buffer, String path, String blockText) {
        if (blockText.length() > maxChars) {
            flushBuffer(result, buffer, path);
            splitOversized(result, path, blockText);
            return;
        }
        if (!buffer.isEmpty() && buffer.length() + blockText.length() + 1 > maxChars) {
            flushBuffer(result, buffer, path);
        }
        if (!buffer.isEmpty()) {
            buffer.append('\n');
        }
        buffer.append(blockText);
        if (buffer.length() >= targetChars) {
            flushBuffer(result, buffer, path);
        }
    }

    private void flushBuffer(List<ChunkDraft> result, StringBuilder buffer, String path) {
        if (!buffer.isEmpty()) {
            result.add(new ChunkDraft(path, buffer.toString()));
            buffer.setLength(0);
        }
    }

    /** 超长段落：先按句末标点与换行切句，句子重组到目标长度；仍超长的句组按字符硬切并留重叠。 */
    private void splitOversized(List<ChunkDraft> result, String path, String text) {
        List<String> pieces = splitIntoSentences(text);
        StringBuilder piece = new StringBuilder();
        for (String sentence : pieces) {
            if (sentence.length() > maxChars) {
                if (!piece.isEmpty()) {
                    result.add(new ChunkDraft(path, piece.toString()));
                    piece.setLength(0);
                }
                hardSplit(result, path, sentence);
                continue;
            }
            if (!piece.isEmpty() && piece.length() + sentence.length() + 1 > maxChars) {
                result.add(new ChunkDraft(path, piece.toString()));
                piece.setLength(0);
            }
            if (!piece.isEmpty()) {
                piece.append('\n');
            }
            piece.append(sentence);
        }
        if (!piece.isEmpty()) {
            result.add(new ChunkDraft(path, piece.toString()));
        }
    }

    private List<String> splitIntoSentences(String text) {
        List<String> sentences = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            current.append(c);
            if (isSentenceEnd(c) || c == '\n') {
                sentences.add(current.toString().strip());
                current.setLength(0);
            }
        }
        if (!current.isEmpty()) {
            sentences.add(current.toString().strip());
        }
        return sentences.stream().filter(s -> !s.isEmpty()).toList();
    }

    private static boolean isSentenceEnd(char c) {
        return c == '。' || c == '！' || c == '？' || c == '；' || c == '.' || c == '!' || c == '?' || c == ';';
    }

    /** 硬切：按 maxChars 切片，重叠 overlapChars，用代码点边界避免切断代理对。 */
    private void hardSplit(List<ChunkDraft> result, String path, String text) {
        int step = maxChars - overlapChars;
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + maxChars, text.length());
            end = clampToCodePointBoundaries(text, start, end);
            result.add(new ChunkDraft(path, text.substring(start, end)));
            if (end >= text.length()) {
                break;
            }
            start = end - overlapChars;
            start = clampToCodePointBoundaries(text, 0, start);
            if (start <= 0) {
                start = Math.min(step, text.length());
            }
        }
    }

    private static int clampToCodePointBoundaries(String text, int rangeStart, int candidate) {
        while (candidate > rangeStart && candidate < text.length()
                && Character.isHighSurrogate(text.charAt(candidate - 1))
                && Character.isLowSurrogate(text.charAt(candidate))) {
            candidate--;
        }
        return candidate;
    }

    private static void updateHeadingStack(List<String> stack, ParsedBlock heading) {
        while (stack.size() >= heading.headingLevel()) {
            stack.removeLast();
        }
        stack.add(heading.text());
    }

    private static String headingPathOf(List<String> stack) {
        if (stack.isEmpty()) {
            return null;
        }
        String joined = String.join(HEADING_PATH_SEPARATOR, stack);
        if (joined.length() > HEADING_PATH_MAX_CHARS) {
            return joined.substring(joined.length() - HEADING_PATH_MAX_CHARS);
        }
        return joined;
    }
}
