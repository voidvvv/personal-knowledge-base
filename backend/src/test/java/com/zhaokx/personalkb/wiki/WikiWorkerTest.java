package com.zhaokx.personalkb.wiki;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.DeepSeekProperties;
import com.zhaokx.personalkb.llm.ChatUsage;
import com.zhaokx.personalkb.llm.LlmException;
import com.zhaokx.personalkb.wiki.WikiTypes.Claim;
import com.zhaokx.personalkb.wiki.WikiTypes.Source;
import com.zhaokx.personalkb.wiki.WikiTypes.Task;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.env.MockEnvironment;

class WikiWorkerTest {

    @Test
    void failureMessageKeepsActionableCauses() {
        assertThat(WikiWorker.failureMessage(new ApiException(ErrorCode.WIKI_CONFLICT, "Wiki 模型编译超时")))
                .isEqualTo("Wiki 模型编译超时");
        assertThat(WikiWorker.failureMessage(new LlmException(ErrorCode.LLM_TIMEOUT, "synthetic_marker")))
                .isEqualTo("Wiki 编译模型请求超时，请稍后重试");
        assertThat(WikiWorker.failureMessage(new DataAccessResourceFailureException("db")))
                .isEqualTo("Wiki 编译存储失败，可重试");
        assertThat(WikiWorker.failureMessage(new IllegalStateException("unexpected")))
                .isEqualTo("编译模型或存储调用失败，可重试");
    }

    @Test
    void truncatedSecondBatchDoesNotSaveFirstBatchOrCallEmbeddings() {
        var task = new Task(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "RUNNING",
                1, null, null, null, null, Instant.now());
        var claim = new Claim(task, UUID.randomUUID());
        var sources = IntStream.range(0, 13).mapToObj(i -> new Source(UUID.randomUUID(), task.documentId(),
                1, i, "section", "fixture", "test evidence")).toList();
        var tasks = mock(WikiTaskStore.class);
        var store = mock(WikiStore.class);
        var writes = mock(WikiWrites.class);
        var embeddings = mock(WikiVectors.class);
        when(tasks.heartbeat(claim)).thenReturn(true);
        when(store.sourceChunks(task.categoryId(), task.documentId(), Integer.MAX_VALUE, 0)).thenReturn(sources);
        var calls = new AtomicInteger();
        var compiler = new WikiCompiler((request, listener) -> {
            if (calls.incrementAndGet() == 1) {
                listener.onDelta("""
                        {"pages":[{"slug":"api","title":"API","pageType":"GUIDE","blocks":[
                          {"markdown":"test","citations":[{"chunkId":"%s","quote":"test evidence"}]}]}]}
                        """.formatted(sources.getFirst().chunkId()));
                listener.onComplete(new ChatUsage(10, 100, "stop"));
            } else {
                listener.onDelta("{\"pages\":[");
                listener.onComplete(new ChatUsage(10, 8192, "length"));
            }
        }, new DeepSeekProperties("https://example.invalid", "", "fixture", 1, 2048, 0.0), new MockEnvironment());
        var worker = new WikiWorker(new WikiProperties(true, false, false), tasks, store, writes, compiler, embeddings);
        try {
            worker.compile(claim);
            assertThat(calls.get()).isEqualTo(2);
            verify(tasks).fail(claim, "Wiki 模型输出达到长度上限，请拆分文档后再编译");
            verifyNoInteractions(writes, embeddings);
        } finally {
            worker.stop();
            compiler.stop();
        }
    }
}
