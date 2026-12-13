package com.zhaokx.personalkb.wiki;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.wiki.WikiTypes.Claim;
import com.zhaokx.personalkb.wiki.WikiTypes.Compilation;
import com.zhaokx.personalkb.wiki.WikiTypes.Source;
import com.zhaokx.personalkb.wiki.WikiVectors.Vector;
import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class WikiWorker {

    private static final Logger log = LoggerFactory.getLogger(WikiWorker.class);

    private final WikiProperties properties;
    private final WikiTaskStore tasks;
    private final WikiStore store;
    private final WikiWrites writes;
    private final WikiCompiler compiler;
    private final WikiVectors embeddings;
    private final AtomicBoolean active = new AtomicBoolean();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("wiki-worker").factory());

    WikiWorker(WikiProperties properties, WikiTaskStore tasks, WikiStore store, WikiWrites writes,
            WikiCompiler compiler, WikiVectors embeddings) {
        this.properties = properties;
        this.tasks = tasks;
        this.store = store;
        this.writes = writes;
        this.compiler = compiler;
        this.embeddings = embeddings;
    }

    @Scheduled(fixedDelayString = "${app.wiki.poll-interval-ms:2000}")
    void poll() {
        if (!properties.enabled() || !active.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                Claim claim = tasks.claim(properties.autoCompileEnabled());
                if (claim != null) {
                    compile(claim);
                }
            } catch (RuntimeException ex) {
                log.warn("Wiki 编译队列执行失败，类型 {}", ex.getClass().getSimpleName());
            } finally {
                active.set(false);
            }
        });
    }

    void compile(Claim claim) {
        try {
            var task = claim.task();
            List<Source> sources = store.sourceChunks(task.categoryId(), task.documentId(), Integer.MAX_VALUE, 0).stream()
                    .filter(source -> source.revision() == task.ingestRevision()).toList();
            Compilation result = compiler.compile(sources,
                    store.compilerContext(task.categoryId(), sources.isEmpty() ? "" : sources.getFirst().documentTitle()),
                    null, () -> tasks.heartbeat(claim));
            Map<String, Vector> vectors = result.pages().stream().collect(Collectors.toMap(
                    draft -> draft.slug(), draft -> vectors(claim, WikiValidation.markdown(draft))));
            writes.apply(claim, result, vectors);
        } catch (RuntimeException ex) {
            String error = ex instanceof ApiException ? ex.getMessage() : "编译模型或存储调用失败，可重试";
            log.warn("Wiki 任务 {} 失败，类型 {}", claim.task().id(), ex.getClass().getSimpleName());
            tasks.fail(claim, error);
        }
    }

    private Vector vectors(Claim claim, String text) {
        if (!tasks.heartbeat(claim)) {
            throw WikiValidation.conflict("编译任务已失去租约");
        }
        return embeddings.embed(text);
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }
}
