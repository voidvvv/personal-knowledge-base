package com.zhaokx.personalkb.storage.migration;

import java.util.ArrayList;
import java.util.List;

/**
 * 迁移/校验结果：逐项动作 + 汇总。动作刻意区分「已存在且一致」「冲突未覆盖」等，
 * 便于分页/回滚/增量复核时直接看清单，不依赖日志。
 */
public record MigrationReport(String mode, String source, String target, List<Item> items) {

    public enum Action {
        PLANNED,
        COPIED,
        ALREADY_PRESENT,
        CONFLICT,
        SKIPPED_UNREFERENCED,
        MISSING,
        MISMATCH,
        FAILED,
        RESTORED,
        DELETED,
        ROLLBACK_SKIPPED
    }

    public record Item(String key, String sha256, long size, Action action, String detail) {
    }

    public MigrationReport {
        items = List.copyOf(items);
    }

    public long count(Action action) {
        return items.stream().filter(item -> item.action() == action).count();
    }

    /** 校验/复制是否算失败：失败、回读不一致、缺失、冲突（冲突是否失败由调用方决定）。 */
    public boolean hasFailures() {
        return items.stream().anyMatch(item -> item.action() == Action.FAILED
                || item.action() == Action.MISMATCH
                || item.action() == Action.MISSING);
    }

    public boolean hasConflicts() {
        return items.stream().anyMatch(item -> item.action() == Action.CONFLICT);
    }

    public List<String> failureKeys() {
        List<String> keys = new ArrayList<>();
        for (Item item : items) {
            if (item.action() == Action.FAILED || item.action() == Action.MISMATCH
                    || item.action() == Action.MISSING) {
                keys.add(item.key());
            }
        }
        return keys;
    }

    /** 人类可读汇总，不含任何凭据。 */
    public String summary() {
        return "mode=" + mode + " items=" + items.size()
                + " planned=" + count(Action.PLANNED)
                + " copied=" + count(Action.COPIED)
                + " alreadyPresent=" + count(Action.ALREADY_PRESENT)
                + " restored=" + count(Action.RESTORED)
                + " deleted=" + count(Action.DELETED)
                + " conflicts=" + count(Action.CONFLICT)
                + " missing=" + count(Action.MISSING)
                + " mismatch=" + count(Action.MISMATCH)
                + " failed=" + count(Action.FAILED)
                + " skippedUnreferenced=" + count(Action.SKIPPED_UNREFERENCED);
    }

    /** 机器可读报告（字段固定、字符串转义），便于验收存档。 */
    public String toJson() {
        StringBuilder json = new StringBuilder(512);
        json.append("{\"mode\":\"").append(escape(mode))
                .append("\",\"source\":\"").append(escape(source))
                .append("\",\"target\":\"").append(escape(target))
                .append("\",\"summary\":\"").append(escape(summary()))
                .append("\",\"items\":[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            Item item = items.get(i);
            json.append("{\"key\":\"").append(escape(item.key()))
                    .append("\",\"sha256\":\"").append(escape(item.sha256()))
                    .append("\",\"size\":").append(item.size())
                    .append(",\"action\":\"").append(item.action())
                    .append("\",\"detail\":\"").append(escape(item.detail()))
                    .append("\"}");
        }
        return json.append("]}").toString();
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder escaped = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> escaped.append(c);
            }
        }
        return escaped.toString();
    }
}
