package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoSuggestion;
import com.zhaokx.personalkb.memo.domain.MemoSuggestionState;
import com.zhaokx.personalkb.memo.domain.MemoSuggestionType;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 17.8.2 模型输出的逐项校验，以及 organize_suggestions 的存取（application 层，
 * domain 不依赖 Jackson）。
 *
 * <p>校验口径照 17.8.2 的表：整个输出不是 JSON 对象按失败处理；是对象则逐项校验，
 * 不过的那一项丢掉、其余照留。期限的 evidence 必须是备忘正文里的原文子串——
 * 文档要求详情展示「期限所依据的那段原文」，不收模型编造的「原文」。
 *
 * <p>日期只接受 {@code YYYY-MM-DD}（北京时间），有效期至按 17.3 换算成当天 23:59:59；
 * 生效时间取当天 00:00。库里按世界时存（ISO instant）。
 */
public final class MemoSuggestionCodec {

    /** 与 TimeParseService 同一口径：真实模型偶发把 JSON 包进最外层代码围栏。 */
    private static final Pattern OUTERMOST_FENCE = Pattern.compile(
            "^```[A-Za-z0-9]*\\r?\\n(.*)\\r?\\n```[\\s]*$", Pattern.DOTALL);
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter ISO_INSTANT = DateTimeFormatter.ISO_INSTANT;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private MemoSuggestionCodec() {
    }

    /**
     * 模型输出校验结果：wholeValid=false 表示整个输出不是 JSON 对象（按失败处理）；
     * wholeValid=true 且 suggestions 为空表示三项都不剩（NO_SUGGESTION）。
     */
    public record Output(boolean wholeValid, List<MemoSuggestion> suggestions) {

        public static Output invalid() {
            return new Output(false, List.of());
        }

        public static Output valid(List<MemoSuggestion> suggestions) {
            return new Output(true, List.copyOf(suggestions));
        }
    }

    /**
     * 逐项校验模型输出。candidateIds 是给模型的那几条候选的备忘编号，supersede 只能从中选；
     * candidateContents 用于生成时记下目标正文前 30 字，content 用于校验期限的原文证据。
     */
    public static Output parseModelOutput(String raw, UUID selfDocumentId, Map<UUID, String> candidateContents,
            Instant recordedAt, String content) {
        String candidate = stripOutermostCodeFence(raw);
        JsonNode node;
        try {
            node = JSON.readTree(candidate);
        } catch (RuntimeException ex) {
            return Output.invalid();
        }
        if (node == null || !node.isObject()) {
            return Output.invalid();
        }
        List<MemoSuggestion> suggestions = new ArrayList<>(3);
        MemoSuggestion kind = parseKind(node.get("kind"));
        if (kind != null) {
            suggestions.add(kind);
        }
        MemoSuggestion validity = parseValidity(node.get("validity"), recordedAt, content);
        if (validity != null) {
            suggestions.add(validity);
        }
        MemoSuggestion supersede = parseSupersede(node.get("supersede"), selfDocumentId,
                candidateContents);
        if (supersede != null) {
            suggestions.add(supersede);
        }
        return Output.valid(suggestions);
    }

    private static MemoSuggestion parseKind(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (!node.isString()) {
            return null;
        }
        String raw = node.asString("").strip();
        for (MemoKind kind : MemoKind.values()) {
            if (kind.name().equals(raw)) {
                return MemoSuggestion.kind(kind);
            }
        }
        return null;
    }

    private static MemoSuggestion parseValidity(JsonNode node, Instant recordedAt, String content) {
        if (node == null || node.isNull() || node.isMissingNode() || !node.isObject()) {
            return null;
        }
        String rawUntil = text(node.get("validUntil"));
        if (rawUntil == null) {
            return null;
        }
        Instant validUntil = parseEndOfDay(rawUntil);
        if (validUntil == null) {
            return null;
        }
        Instant validFrom = null;
        String rawFrom = text(node.get("validFrom"));
        if (rawFrom != null && !rawFrom.isBlank()) {
            validFrom = parseStartOfDay(rawFrom);
            if (validFrom == null) {
                return null;
            }
            if (!validFrom.isBefore(validUntil)) {
                return null;
            }
        }
        if (recordedAt != null && validUntil.isBefore(recordedAt)) {
            return null;
        }
        String evidence = text(node.get("evidence"));
        if (evidence == null || evidence.isBlank()) {
            return null;
        }
        // 17.8.2/FR-L2：详情要展示期限所依据的原文；不是正文子串的视为不可信，丢掉这一项。
        if (content == null || !content.contains(evidence.strip())) {
            return null;
        }
        return MemoSuggestion.validity(validFrom, validUntil, evidence.strip());
    }

    private static MemoSuggestion parseSupersede(JsonNode node, UUID selfDocumentId,
            Map<UUID, String> candidateContents) {
        if (node == null || node.isNull() || node.isMissingNode() || !node.isObject()) {
            return null;
        }
        String rawTarget = text(node.get("targetMemoId"));
        if (rawTarget == null) {
            return null;
        }
        UUID target;
        try {
            target = UUID.fromString(rawTarget.strip());
        } catch (IllegalArgumentException ex) {
            return null;
        }
        if (target.equals(selfDocumentId) || !candidateContents.containsKey(target)) {
            return null;
        }
        String reason = text(node.get("reason"));
        String preview = MemoSuggestion.previewOf(candidateContents.get(target));
        return MemoSuggestion.supersede(target, reason == null ? "" : reason.strip(), preview);
    }

    /** JSON 字符串取值；null/缺字段/非字符串都返回 null。 */
    private static String text(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode() || !node.isString()) {
            return null;
        }
        return node.asString(null);
    }

    private static Instant parseEndOfDay(String raw) {
        LocalDate date = parseDate(raw);
        return date == null ? null : date.atTime(LocalTime.of(23, 59, 59)).atZone(BEIJING).toInstant();
    }

    private static Instant parseStartOfDay(String raw) {
        LocalDate date = parseDate(raw);
        return date == null ? null : date.atStartOfDay(BEIJING).toInstant();
    }

    private static LocalDate parseDate(String raw) {
        String value = raw == null ? null : raw.strip();
        if (value == null || !DATE.matcher(value).matches()) {
            return null;
        }
        try {
            // LocalDate.parse 是严格解析：2026-02-30 这类不存在的日期会抛异常
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    /** 库里建议数组 → 领域对象；坏 JSON 按空数组处理（不让详情打不开）。 */
    public static List<MemoSuggestion> deserialize(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        JsonNode node;
        try {
            node = JSON.readTree(raw);
        } catch (RuntimeException ex) {
            return List.of();
        }
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<MemoSuggestion> result = new ArrayList<>(node.size());
        for (int i = 0; i < node.size(); i++) {
            MemoSuggestion suggestion = deserializeItem(node.get(i));
            if (suggestion != null) {
                result.add(suggestion);
            }
        }
        return List.copyOf(result);
    }

    private static MemoSuggestion deserializeItem(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        MemoSuggestionType type = MemoSuggestionType.fromWireValue(text(node.get("type"))).orElse(null);
        if (type == null) {
            return null;
        }
        MemoSuggestionState state = MemoSuggestionState.fromWireValue(
                text(node.get("state")), MemoSuggestionState.PENDING);
        return switch (type) {
            case KIND -> new MemoSuggestion(type, state, parseKindValue(text(node.get("value"))),
                    null, null, null, null, null, null);
            case VALIDITY -> new MemoSuggestion(type, state, null,
                    parseInstant(text(node.get("validFrom"))), parseInstant(text(node.get("validUntil"))),
                    text(node.get("evidence")), null, null, null);
            case SUPERSEDE -> new MemoSuggestion(type, state, null, null, null, null,
                    parseUuid(text(node.get("targetMemoId"))), text(node.get("reason")),
                    text(node.get("targetPreview")));
            default -> throw new IllegalStateException("未知建议类型: " + type);
        };
    }

    private static MemoKind parseKindValue(String raw) {
        if (raw == null) {
            return null;
        }
        for (MemoKind kind : MemoKind.values()) {
            if (kind.name().equals(raw)) {
                return kind;
            }
        }
        return null;
    }

    private static UUID parseUuid(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static Instant parseInstant(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** 领域对象 → 入库 jsonb 文本（日期存世界时 ISO instant）。 */
    public static String serialize(List<MemoSuggestion> suggestions) {
        ArrayNode array = JSON.createArrayNode();
        for (MemoSuggestion suggestion : suggestions) {
            array.add(serializeItem(suggestion));
        }
        return array.toString();
    }

    private static ObjectNode serializeItem(MemoSuggestion suggestion) {
        ObjectNode item = JSON.createObjectNode();
        item.put("type", suggestion.type().wireValue());
        item.put("state", suggestion.state().name());
        switch (suggestion.type()) {
            case KIND -> {
                if (suggestion.kind() != null) {
                    item.put("value", suggestion.kind().name());
                }
            }
            case VALIDITY -> {
                putInstant(item, "validFrom", suggestion.validFrom());
                putInstant(item, "validUntil", suggestion.validUntil());
                if (suggestion.evidence() != null) {
                    item.put("evidence", suggestion.evidence());
                }
            }
            case SUPERSEDE -> {
                if (suggestion.targetMemoId() != null) {
                    item.put("targetMemoId", suggestion.targetMemoId().toString());
                }
                if (suggestion.targetPreview() != null) {
                    item.put("targetPreview", suggestion.targetPreview());
                }
                if (suggestion.reason() != null) {
                    item.put("reason", suggestion.reason());
                }
            }
            default -> throw new IllegalStateException("未知建议类型: " + suggestion.type());
        }
        return item;
    }

    private static void putInstant(ObjectNode item, String field, Instant value) {
        if (value == null) {
            item.putNull(field);
        } else {
            item.put(field, ISO_INSTANT.format(value));
        }
    }

    /** 序列化结果转 JsonNode（响应里 suggestions 用 JsonNode 携带）。 */
    public static JsonNode toJsonNode(List<MemoSuggestion> suggestions) {
        return JSON.readTree(serialize(suggestions));
    }

    private static String stripOutermostCodeFence(String answer) {
        if (answer == null) {
            return null;
        }
        java.util.regex.Matcher matcher = OUTERMOST_FENCE.matcher(answer);
        return matcher.matches() ? matcher.group(1) : answer;
    }
}
