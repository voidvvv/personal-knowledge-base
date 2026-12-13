package com.zhaokx.personalkb.wiki;

import com.zhaokx.personalkb.wiki.WikiTypes.DiffLine;
import java.util.ArrayList;
import java.util.List;

final class WikiDiff {

    private static final long MAX_MATRIX_SIZE = 1_000_000L;

    private WikiDiff() {
    }

    static List<DiffLine> compare(String before, String after) {
        String[] oldLines = before.lines().toArray(String[]::new);
        String[] newLines = after.lines().toArray(String[]::new);
        if ((oldLines.length + 1L) * (newLines.length + 1L) > MAX_MATRIX_SIZE) {
            return wholeText(oldLines, newLines);
        }
        int[][] common = new int[oldLines.length + 1][newLines.length + 1];
        for (int oldIndex = oldLines.length - 1; oldIndex >= 0; oldIndex--) {
            for (int newIndex = newLines.length - 1; newIndex >= 0; newIndex--) {
                common[oldIndex][newIndex] = oldLines[oldIndex].equals(newLines[newIndex])
                        ? common[oldIndex + 1][newIndex + 1] + 1
                        : Math.max(common[oldIndex + 1][newIndex], common[oldIndex][newIndex + 1]);
            }
        }
        return lines(oldLines, newLines, common);
    }

    private static List<DiffLine> lines(String[] oldLines, String[] newLines, int[][] common) {
        List<DiffLine> result = new ArrayList<>();
        int oldIndex = 0;
        int newIndex = 0;
        while (oldIndex < oldLines.length || newIndex < newLines.length) {
            if (oldIndex < oldLines.length && newIndex < newLines.length && oldLines[oldIndex].equals(newLines[newIndex])) {
                result.add(new DiffLine("CONTEXT", oldLines[oldIndex++]));
                newIndex++;
            } else if (oldIndex < oldLines.length
                    && (newIndex == newLines.length || common[oldIndex + 1][newIndex] >= common[oldIndex][newIndex + 1])) {
                result.add(new DiffLine("REMOVED", oldLines[oldIndex++]));
            } else {
                result.add(new DiffLine("ADDED", newLines[newIndex++]));
            }
        }
        return List.copyOf(result);
    }

    private static List<DiffLine> wholeText(String[] oldLines, String[] newLines) {
        return List.of(new DiffLine("REMOVED", String.join("\n", oldLines)),
                new DiffLine("ADDED", String.join("\n", newLines)));
    }
}
