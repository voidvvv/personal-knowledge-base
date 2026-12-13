package com.zhaokx.personalkb.wiki;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.wiki.WikiTypes.Block;
import com.zhaokx.personalkb.wiki.WikiTypes.Citation;
import com.zhaokx.personalkb.wiki.WikiTypes.Draft;
import com.zhaokx.personalkb.wiki.WikiTypes.Evidence;
import com.zhaokx.personalkb.wiki.WikiTypes.Source;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class WikiValidation {

    static final int MAX_BLOCKS = 160;
    private static final int MAX_MARKDOWN = 180_000;
    private static final Pattern SLUG = Pattern.compile("[\\p{L}\\p{N}]+(?:-[\\p{L}\\p{N}]+)*");
    private static final Pattern NON_SLUG = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern EDGE_HYPHENS = Pattern.compile("^-+|-+$");
    private static final Pattern LINK = Pattern.compile("\\[\\[([^\\]\\r\\n|]+)(?:\\|[^\\]\\r\\n]+)?]]");

    private WikiValidation() {
    }

    static String slugFor(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        String slug = NON_SLUG.matcher(normalized).replaceAll("-");
        return EDGE_HYPHENS.matcher(truncate(slug, 140)).replaceAll("");
    }

    static Draft normalize(Draft supplied) {
        if (supplied == null || supplied.pageType() == null || supplied.blocks() == null
                || supplied.blocks().isEmpty() || supplied.blocks().size() > MAX_BLOCKS) {
            throw invalid("必须提供页面类型及 1 到 " + MAX_BLOCKS + " 个内容块");
        }
        String slug = checked(supplied.slug(), 140, "页面名称");
        if (!SLUG.matcher(slug).matches() || !slugFor(slug).equals(slug)) {
            throw invalid("页面名称只能包含规范化的小写字母、汉字、数字及连字符");
        }
        String title = checked(supplied.title(), 255, "标题");
        List<String> aliases = normalizeItems(supplied.aliases(), 20, 140).stream()
                .map(WikiValidation::slugFor).filter(alias -> !alias.isEmpty() && !alias.equals(slug)).distinct().toList();
        List<String> conflicts = normalizeItems(supplied.conflicts(), 30, 500);
        List<Block> blocks = supplied.blocks().stream().map(WikiValidation::normalizeBlock).distinct().toList();
        if (blocks.stream().mapToInt(block -> block.markdown().length()).sum() > MAX_MARKDOWN) {
            throw invalid("Wiki 正文超出长度限制");
        }
        return new Draft(slug, supplied.pageType(), title, aliases, blocks, conflicts);
    }

    private static Block normalizeBlock(Block block) {
        if (block == null || block.citations() == null || block.citations().isEmpty() || block.citations().size() > 12) {
            throw invalid("每个内容块须绑定 1 到 12 条原文证据");
        }
        String text = checked(block.markdown(), 8000, "内容块");
        List<Citation> citations = block.citations().stream().map(citation -> {
            if (citation == null || citation.chunkId() == null) {
                throw invalid("证据缺少原文分块编号");
            }
            return new Citation(citation.chunkId(), checked(citation.quote(), 2000, "原文引句"));
        }).distinct().toList();
        return new Block(text, citations);
    }

    private static List<String> normalizeItems(List<String> items, int limit, int maxLength) {
        if (items == null) {
            return List.of();
        }
        if (items.size() > limit) {
            throw invalid("别名或冲突数量超过限制");
        }
        return items.stream().map(item -> checked(item, maxLength, "别名或冲突")).distinct().toList();
    }

    static String checked(String text, int max, String label) {
        if (text == null || text.isBlank() || text.strip().length() > max || text.indexOf(0) >= 0) {
            throw invalid(label + "不能为空，最长 " + max + " 字符");
        }
        return text.strip();
    }

    static String truncate(String text, int length) {
        int count = text.codePointCount(0, text.length());
        return count <= length ? text : text.substring(0, text.offsetByCodePoints(0, length));
    }

    static String markdown(Draft draft) {
        return "# " + draft.title().replaceAll("\\R+", " ") + "\n\n"
                + draft.blocks().stream().map(Block::markdown).collect(Collectors.joining("\n\n")) + "\n";
    }

    static List<String> links(String markdown) {
        return LINK.matcher(markdown).results().map(match -> slugFor(match.group(1)))
                .filter(target -> !target.isBlank()).distinct().limit(100).toList();
    }

    static List<UUID> chunkIds(List<Draft> drafts) {
        return drafts.stream().flatMap(draft -> draft.blocks().stream())
                .flatMap(block -> block.citations().stream()).map(Citation::chunkId).distinct().toList();
    }

    static List<Evidence> evidence(Draft draft, Map<UUID, Source> sources) {
        List<Evidence> result = new ArrayList<>();
        for (int index = 0; index < draft.blocks().size(); index++) {
            for (Citation citation : draft.blocks().get(index).citations()) {
                result.add(evidence(index, citation, sources.get(citation.chunkId())));
            }
        }
        return List.copyOf(result);
    }

    private static Evidence evidence(int block, Citation citation, Source source) {
        if (source == null) {
            throw invalid("证据已失效或不属于本知识库");
        }
        int start = source.content().indexOf(citation.quote());
        if (start < 0) {
            throw invalid("证据引句与已发布原文不一致");
        }
        return new Evidence(block, source.documentId(), source.revision(), source.chunkId(), source.headingPath(),
                source.chunkIndex(), hash(source.content()), citation.quote(), source.content().codePointCount(0, start),
                source.documentTitle());
    }

    static List<String> lint(Draft draft, boolean protectedPage, Set<String> knownLinks) {
        List<String> warnings = new ArrayList<>(draft.conflicts());
        if (protectedPage) {
            warnings.add("此页面已人工锁定，须显式审核");
        }
        Set<String> text = new HashSet<>();
        if (draft.blocks().stream().anyMatch(block -> !text.add(block.markdown()))) {
            warnings.add("内容块存在相同段落");
        }
        links(markdown(draft)).stream().filter(target -> !knownLinks.contains(target))
                .map(target -> "未找到链接目标 " + target).forEach(warnings::add);
        return List.copyOf(warnings);
    }

    static List<String> terms(String question) {
        String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).strip();
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(normalized),
                        Pattern.compile("[\\p{L}\\p{N}_-]{2,}").matcher(normalized).results()
                                .map(match -> match.group()))
                .filter(token -> !token.isBlank()).distinct().limit(12).toList();
    }

    static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static ApiException invalid(String message) {
        return new ApiException(ErrorCode.BAD_REQUEST, message);
    }

    static ApiException conflict(String message) {
        return new ApiException(ErrorCode.WIKI_CONFLICT, message);
    }

    static ApiException missing(String message) {
        return new ApiException(ErrorCode.NOT_FOUND, message);
    }
}
