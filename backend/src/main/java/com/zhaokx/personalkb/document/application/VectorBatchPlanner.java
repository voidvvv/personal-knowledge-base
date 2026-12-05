package com.zhaokx.personalkb.document.application;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 3.5 向量化批次规划：每批最多 16 条且总字符数不超过 2000（embedding-3 的
 * 保守限制）；顺序保持不变。单条超过字符上限的文本独占一批。
 */
@Component
public class VectorBatchPlanner {

    public static final int MAX_BATCH_ITEMS = 16;
    public static final int MAX_BATCH_CHARS = 2000;

    /** 规划批次；返回的每个批次是输入列表的一个连续子列表（保持顺序）。 */
    public List<List<String>> plan(List<String> texts) {
        List<List<String>> batches = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentChars = 0;
        for (String text : texts) {
            if (text.length() > MAX_BATCH_CHARS) {
                if (!current.isEmpty()) {
                    batches.add(current);
                    current = new ArrayList<>();
                    currentChars = 0;
                }
                batches.add(List.of(text));
                continue;
            }
            boolean itemsFull = current.size() >= MAX_BATCH_ITEMS;
            boolean charsFull = !current.isEmpty() && currentChars + text.length() > MAX_BATCH_CHARS;
            if (itemsFull || charsFull) {
                batches.add(current);
                current = new ArrayList<>();
                currentChars = 0;
            }
            current.add(text);
            currentChars += text.length();
        }
        if (!current.isEmpty()) {
            batches.add(current);
        }
        return List.copyOf(batches);
    }
}
