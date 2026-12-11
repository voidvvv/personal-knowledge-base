package com.zhaokx.personalkb.memo.application;

/**
 * 17.2.2 备忘标题的取法：正文的前 30 个字符，连续空白折叠成一个；正文为空时存"图片备忘"。
 * 30 个字符与 6.3 会话标题的取法相同（17.11：不做成配置项的常量）。
 */
public final class MemoTitle {

    public static final int MAX_CHARS = 30;
    private static final String EMPTY_CONTENT_TITLE = "图片备忘";

    private MemoTitle() {
    }

    public static String of(String content) {
        if (content == null || content.isBlank()) {
            return EMPTY_CONTENT_TITLE;
        }
        String collapsed = content.strip().replaceAll("\\s+", " ");
        return collapsed.length() <= MAX_CHARS ? collapsed : collapsed.substring(0, MAX_CHARS);
    }
}
