package com.zhaokx.personalkb.chat.application;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * docs/05 §3：回答里的编号引用做范围校验，并区分「实际引用」与「召回资料」。
 *
 * <p>模型按系统提示在句末写 [1]、[2]；只有落在 1..sourceCount 里的编号才算实际引用，
 * 越界、0 与非数字写法一律忽略（不抛错，避免一段坏引用让整条回答读不出来）。
 * 召回资料（chat_citation 快照）仍全部保留，两者在响应里分别呈现。
 */
public final class CitationReferenceParser {

    private static final Pattern REFERENCE = Pattern.compile("\\[(\\d{1,3})]");

    private CitationReferenceParser() {
    }

    /** 返回回答里实际引用、且在召回范围内的编号（去重、保序）。 */
    public static Set<Integer> referencedRanks(String answer, int sourceCount) {
        Set<Integer> ranks = new LinkedHashSet<>();
        if (answer == null || answer.isEmpty() || sourceCount <= 0) {
            return ranks;
        }
        Matcher matcher = REFERENCE.matcher(answer);
        while (matcher.find()) {
            int rank = Integer.parseInt(matcher.group(1));
            if (rank >= 1 && rank <= sourceCount) {
                ranks.add(rank);
            }
        }
        return ranks;
    }

    /** 这条召回资料是否在回答里被实际引用；用于 sources/引用的展示分层。 */
    public static boolean isReferenced(String answer, int rank, int sourceCount) {
        return referencedRanks(answer, sourceCount).contains(rank);
    }
}
