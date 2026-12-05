package com.zhaokx.personalkb.chat.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

/**
 * F11：SSE 保活 ping——15 秒无事件发注释行 ": ping"；断开后停止保活。
 * 用可注入的极短间隔驱动真实调度器；SseEmitter 子类捕获真正写出的每个条目
 * （send(Object, MediaType) 是事件构建器写出的必经点，注释行文本以 ":" 开头）。
 */
class SseChatSinkPingTest {

    private static final long PING_INTERVAL_MILLIS = 50L;
    private static final long WAIT_MILLIS = 2000L;

    private ScheduledExecutorService scheduler;
    private RecordingEmitter emitter;
    private SseChatSink sink;

    /** 捕获写出的条目文本；failSends 模拟客户端断开（send 抛异常）。 */
    private static final class RecordingEmitter extends SseEmitter {
        final List<String> sentEntries = new CopyOnWriteArrayList<>();
        volatile boolean failSends;

        RecordingEmitter() {
            super(0L);
        }

        /** SseEmitter.send(SseEventBuilder) 是事件写出入口（内部 invokespecial 直调父类 send(Set)，覆写 send(Set) 拦不到）。 */
        @Override
        public void send(SseEventBuilder builder) {
            if (failSends) {
                throw new IllegalStateException("connection gone");
            }
            for (org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter.DataWithMediaType entry : builder.build()) {
                sentEntries.add(String.valueOf(entry.getData()));
            }
        }
    }

    @BeforeEach
    void setUp() {
        scheduler = Executors.newSingleThreadScheduledExecutor();
        emitter = new RecordingEmitter();
        sink = new SseChatSink(emitter, JsonMapper.builder().build(), scheduler, PING_INTERVAL_MILLIS);
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdownNow();
    }

    private List<String> comments() {
        return emitter.sentEntries.stream().filter(entry -> entry.startsWith(":")).toList();
    }

    private void awaitFirstComment() throws InterruptedException {
        long deadline = System.currentTimeMillis() + WAIT_MILLIS;
        while (comments().isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
    }

    @Test
    void ping_sentPeriodically_asCommentLine() throws InterruptedException {
        awaitFirstComment();
        assertThat(comments()).isNotEmpty();
        assertThat(comments().getFirst()).contains("ping");
    }

    @Test
    void ping_stopsAfterDisconnect() throws InterruptedException {
        awaitFirstComment();
        int commentsBefore = comments().size();
        emitter.failSends = true;
        assertThatCode(() -> sink.sendDelta("一段", UUID.randomUUID())).doesNotThrowAnyException();
        assertThat(sink.isActive()).isFalse();
        Thread.sleep(PING_INTERVAL_MILLIS * 6);
        assertThat(comments().size()).isEqualTo(commentsBefore);
    }
}
