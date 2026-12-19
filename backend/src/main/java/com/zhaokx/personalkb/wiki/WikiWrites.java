package com.zhaokx.personalkb.wiki;

import static com.zhaokx.personalkb.wiki.WikiValidation.conflict;

import com.zhaokx.personalkb.wiki.WikiTypes.Block;
import com.zhaokx.personalkb.wiki.WikiTypes.Citation;
import com.zhaokx.personalkb.wiki.WikiTypes.Claim;
import com.zhaokx.personalkb.wiki.WikiTypes.Compilation;
import com.zhaokx.personalkb.wiki.WikiTypes.Draft;
import com.zhaokx.personalkb.wiki.WikiTypes.Edit;
import com.zhaokx.personalkb.wiki.WikiTypes.Page;
import com.zhaokx.personalkb.wiki.WikiTypes.Policy;
import com.zhaokx.personalkb.wiki.WikiTypes.Review;
import com.zhaokx.personalkb.wiki.WikiTypes.Source;
import com.zhaokx.personalkb.wiki.WikiTypes.Version;
import com.zhaokx.personalkb.wiki.WikiVectors.Vector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class WikiWrites {

    private final WikiService service;
    private final WikiStore store;
    private final WikiTaskStore tasks;

    WikiWrites(WikiService service, WikiStore store, WikiTaskStore tasks) {
        this.service = service;
        this.store = store;
        this.tasks = tasks;
    }

    @Transactional
    public Review edit(UUID category, Edit edit, Vector vector) {
        service.requirePolicy(category, true);
        Draft draft = WikiValidation.normalize(edit.draft());
        Map<UUID, Source> sources = sources(category, List.of(draft));
        Page page = store.getOrCreate(category, draft.slug());
        if (!Objects.equals(page.currentVersion(), edit.baseVersion())) {
            throw conflict("页面已更新。请基于最新发布版本重新编辑");
        }
        Version version = insert(page, draft, "MANUAL", vector, sources, knownNames(category), false);
        return new Review(page, version);
    }

    @Transactional
    public Review decide(UUID id, int number, boolean publish) {
        Page page = service.requirePage(id, false);
        service.requirePolicy(page.categoryId(), true);
        Version version = service.requireVersion(id, number);
        Draft draft = snapshot(page, version);
        Map<UUID, Source> sources = publish ? sources(page.categoryId(), List.of(draft)) : Map.of();
        page = service.requirePage(id, true);
        version = service.requireVersion(id, number);
        if (!"REVIEW".equals(version.state())) {
            throw conflict("该版本已经审核或来源已失效");
        }
        if (publish) {
            checkPublish(page, version, draft, sources);
        } else {
            store.reject(id, number);
        }
        return new Review(store.page(id, false), service.requireVersion(id, number));
    }

    private void checkPublish(Page page, Version version, Draft draft, Map<UUID, Source> sources) {
        if (!Objects.equals(page.currentVersion(), version.baseVersion())) {
            throw conflict("审核期间页面已更新，请基于最新版本重新编辑此建议");
        }
        WikiValidation.evidence(draft, sources);
        checkAliases(page, draft.aliases());
        store.publish(page, version.version(), "MANUAL".equals(version.origin()) || "ROLLBACK".equals(version.origin()));
    }

    @Transactional
    public Review rollback(UUID id, int number, Integer baseline) {
        Page page = service.requirePage(id, false);
        service.requirePolicy(page.categoryId(), true);
        Version target = service.requireVersion(id, number);
        if (!"PUBLISHED".equals(target.state())) {
            throw conflict("只能回滚到证据仍然有效的已发布版本");
        }
        Draft draft = snapshot(page, target);
        Map<UUID, Source> sources = sources(page.categoryId(), List.of(draft));
        page = service.requirePage(id, true);
        if (!Objects.equals(page.currentVersion(), baseline)) {
            throw conflict("页面已更新。请重新加载版本历史");
        }
        Version version = insert(page, draft, "ROLLBACK", Vector.MISSING, sources, knownNames(page.categoryId()), true);
        return new Review(store.page(id, false), version);
    }

    @Transactional
    public Page protect(UUID id, boolean protect) {
        Page page = service.requirePage(id, false);
        service.requirePolicy(page.categoryId(), true);
        store.updateProtection(id, protect);
        return store.page(id, false);
    }

    @Transactional
    public Review capture(UUID message, UUID category, Draft proposal, Vector vector) {
        service.requirePolicy(category, true);
        Review existing = store.capture(message, category);
        if (existing != null) {
            return existing;
        }
        Draft draft = WikiValidation.normalize(proposal);
        Map<UUID, Source> sources = sources(category, List.of(draft));
        if (store.chatSources(message, category).isEmpty()) {
            throw conflict("对话引用已失效，请从当前文档重新提问");
        }
        Page page = store.getOrCreate(category, draft.slug());
        Version version = insert(page, draft, "CHAT", vector, sources, knownNames(category), false);
        store.addCapture(message, category, version);
        return new Review(page, version);
    }

    @Transactional
    public void apply(Claim claim, Compilation result, Map<String, Vector> vectors) {
        UUID category = claim.task().categoryId();
        Policy policy = service.requirePolicy(category, true);
        List<Draft> incoming = result.pages().stream().map(WikiValidation::normalize).toList();
        List<Draft> merged = incoming.stream().map(draft -> merge(category, draft)).toList();
        Map<UUID, Source> sources = sources(category, merged);
        if (!tasks.lockSource(claim)) {
            throw conflict("来源文档已切换到新版本");
        }
        Set<String> names = knownNames(category);
        for (int index = 0; index < merged.size(); index++) {
            Draft draft = merged.get(index);
            Page page = store.getOrCreate(category, draft.slug());
            Vector vector = WikiValidation.markdown(draft).equals(WikiValidation.markdown(incoming.get(index)))
                    ? vectors.getOrDefault(incoming.get(index).slug(), Vector.MISSING) : Vector.MISSING;
            Version resultVersion = insert(page, draft, "COMPILE", vector, sources, names,
                    policy.autoPublish() && !page.protectedPage() && !store.requiresRepair(page.id()));
            if ("PUBLISHED".equals(resultVersion.state())) {
                names.add(draft.slug());
            }
        }
        if (!tasks.complete(claim, result)) {
            throw conflict("编译任务已失去租约");
        }
    }

    private Draft merge(UUID category, Draft incoming) {
        Page page = store.findPage(category, incoming.slug());
        if (page == null || page.currentVersion() == null) {
            return incoming;
        }
        Version version = service.requireVersion(page.id(), page.currentVersion());
        Map<String, List<Citation>> grouped = new LinkedHashMap<>();
        Stream.concat(version.blocks().stream(), incoming.blocks().stream()).forEach(block ->
                grouped.computeIfAbsent(block.markdown(), ignored -> new ArrayList<>()).addAll(block.citations()));
        List<Block> blocks = grouped.entrySet().stream()
                .map(entry -> new Block(entry.getKey(), entry.getValue().stream().distinct().limit(12).toList())).toList();
        List<String> aliases = Stream.concat(version.aliases().stream(), incoming.aliases().stream())
                .distinct().limit(20).toList();
        List<String> conflicts = Stream.concat(version.conflicts().stream(), incoming.conflicts().stream())
                .distinct().limit(30).toList();
        return WikiValidation.normalize(new Draft(page.slug(), version.pageType(), version.title(),
                aliases, blocks, conflicts));
    }

    private Version insert(Page page, Draft draft, String origin, Vector vector, Map<UUID, Source> sources,
            Set<String> knownNames, boolean autoApprove) {
        String markdown = WikiValidation.markdown(draft);
        var evidence = WikiValidation.evidence(draft, sources);
        checkAliases(page, draft.aliases());
        List<String> warnings = WikiValidation.lint(draft, page.protectedPage() && "COMPILE".equals(origin), knownNames);
        int number = store.insertVersion(page, draft, origin, warnings, markdown, vector.value(), vector.model());
        store.insertEvidence(page.id(), number, evidence);
        store.insertLinks(page.id(), number, WikiValidation.links(markdown));
        if (autoApprove && (warnings.isEmpty() || "ROLLBACK".equals(origin))) {
            store.publish(page, number, "ROLLBACK".equals(origin));
        }
        return service.requireVersion(page.id(), number);
    }

    private Map<UUID, Source> sources(UUID category, List<Draft> drafts) {
        return store.lockSources(category, WikiValidation.chunkIds(drafts)).stream()
                .collect(Collectors.toMap(Source::chunkId, Function.identity()));
    }

    private Set<String> knownNames(UUID category) {
        Set<String> names = new HashSet<>();
        store.index(category).forEach(page -> {
            names.add(page.slug());
            names.addAll(page.aliases());
        });
        return names;
    }

    private void checkAliases(Page page, List<String> aliases) {
        for (String alias : aliases) {
            Page owner = store.findPage(page.categoryId(), alias);
            if (owner != null && !page.id().equals(owner.id())) {
                throw conflict("别名已被另一页面使用：" + alias);
            }
        }
    }

    private static Draft snapshot(Page page, Version version) {
        return new Draft(page.slug(), version.pageType(), version.title(), version.aliases(), version.blocks(), List.of());
    }
}
