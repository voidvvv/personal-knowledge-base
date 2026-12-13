package com.zhaokx.personalkb.wiki;

import static com.zhaokx.personalkb.wiki.WikiValidation.conflict;
import static com.zhaokx.personalkb.wiki.WikiValidation.missing;

import com.zhaokx.personalkb.wiki.WikiTypes.Change;
import com.zhaokx.personalkb.wiki.WikiTypes.Detail;
import com.zhaokx.personalkb.wiki.WikiTypes.DiffLine;
import com.zhaokx.personalkb.wiki.WikiTypes.Evidence;
import com.zhaokx.personalkb.wiki.WikiTypes.Issues;
import com.zhaokx.personalkb.wiki.WikiTypes.Lookup;
import com.zhaokx.personalkb.wiki.WikiTypes.Page;
import com.zhaokx.personalkb.wiki.WikiTypes.Policy;
import com.zhaokx.personalkb.wiki.WikiTypes.Review;
import com.zhaokx.personalkb.wiki.WikiTypes.SearchHit;
import com.zhaokx.personalkb.wiki.WikiTypes.Source;
import com.zhaokx.personalkb.wiki.WikiTypes.Summary;
import com.zhaokx.personalkb.wiki.WikiTypes.Task;
import com.zhaokx.personalkb.wiki.WikiTypes.Version;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class WikiService {

    private final WikiProperties properties;
    private final WikiStore store;
    private final WikiTaskStore tasks;

    WikiService(WikiProperties properties, WikiStore store, WikiTaskStore tasks) {
        this.properties = properties;
        this.store = store;
        this.tasks = tasks;
    }

    void requireEnabled() {
        if (!properties.enabled()) {
            throw missing("Wiki 功能尚未启用");
        }
    }

    Policy requirePolicy(UUID category, boolean lock) {
        requireEnabled();
        Policy policy = store.policy(category, lock);
        if (policy == null || !policy.enabled()) {
            throw missing("该知识库尚未启用 Wiki");
        }
        return policy;
    }

    List<Policy> policies() {
        requireEnabled();
        return store.policies();
    }

    Policy updatePolicy(Policy policy) {
        requireEnabled();
        Policy saved = store.updatePolicy(policy);
        if (saved == null) {
            throw missing("找不到可启用 Wiki 的知识库");
        }
        return saved;
    }

    List<Summary> index(UUID category) {
        requirePolicy(category, false);
        return store.index(category);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<SearchHit> search(UUID category, String query, WikiVectors.Vector vector) {
        requirePolicy(category, false);
        return store.search(List.of(category), WikiValidation.checked(query, 400, "关键词"), 20,
                vector.value(), vector.model());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Lookup lookup(UUID category, String query, WikiVectors.Vector vector) {
        List<SearchHit> pages = search(category, query, vector);
        return new Lookup(pages, store.searchOriginal(category, query, vector.value(), vector.model()));
    }

    Page requirePage(UUID id, boolean lock) {
        Page page = store.page(id, lock);
        if (page == null) {
            throw missing("Wiki 页面不存在");
        }
        requirePolicy(page.categoryId(), false);
        return page;
    }

    Version requireVersion(UUID id, int number) {
        Version version = store.version(id, number);
        if (version == null) {
            throw missing("Wiki 版本不可用");
        }
        return version;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(UUID id) {
        Page page = requirePage(id, false);
        if (page.currentVersion() == null) {
            throw missing("此页面没有当前发布版本");
        }
        return new Detail(page, requireVersion(id, page.currentVersion()),
                store.evidence(id, page.currentVersion(), true), store.links(id, false), store.links(id, true));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail bySlug(UUID category, String slug) {
        requirePolicy(category, false);
        Page page = store.findPage(category, WikiValidation.slugFor(slug));
        if (page == null) {
            throw missing("Wiki 页面不存在");
        }
        return detail(page.id());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Version> history(UUID id) {
        requirePage(id, false);
        return store.history(id);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<DiffLine> diff(UUID id, int from, int to) {
        requirePage(id, false);
        String before = from == 0 ? "" : requireVersion(id, from).markdown();
        return WikiDiff.compare(before, requireVersion(id, to).markdown());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Review> reviews(UUID category) {
        requirePolicy(category, false);
        return store.reviews(category);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Issues issues(UUID category) {
        requirePolicy(category, false);
        return new Issues(store.issues(category), store.lastLint(category));
    }

    String export(UUID category) {
        requirePolicy(category, false);
        return store.export(category);
    }

    List<Change> changes(UUID category) {
        requirePolicy(category, false);
        return store.changes(category);
    }

    List<Source> sourceChunks(UUID category, UUID document, int offset) {
        requirePolicy(category, false);
        return store.sourceChunks(category, document, 25, offset);
    }

    @Transactional
    public Task enqueue(UUID document) {
        requireEnabled();
        Task task = tasks.enqueue(document);
        if (task == null) {
            throw conflict("编译需要已就绪的普通文档以及已启用的 Wiki 知识库");
        }
        return task;
    }

    List<Task> tasks(UUID category) {
        requirePolicy(category, false);
        return tasks.list(category);
    }

    Task retry(UUID id) {
        requireEnabled();
        Task task = tasks.retry(id);
        if (task == null) {
            throw conflict("只有启用了 Wiki 的知识库中的失败任务可以重试");
        }
        return task;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Evidence> versionSources(UUID id, int version) {
        requirePage(id, false);
        return store.evidence(id, requireVersion(id, version).version(), false);
    }
}
