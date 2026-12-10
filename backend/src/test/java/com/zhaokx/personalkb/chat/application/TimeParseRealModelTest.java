package com.zhaokx.personalkb.chat.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.common.config.DeepSeekProperties;
import com.zhaokx.personalkb.common.config.RagProperties;
import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatUsage;
import com.zhaokx.personalkb.llm.LlmException;
import com.zhaokx.personalkb.llm.deepseek.DeepSeekChatAdapter;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.ObjectMapper;

/**
 * 17.6.6 网页对话按时间查在真实对话模型（DeepSeek）下的冒烟测试，也是 2026-12-10 缺陷的
 * 回归证据：提示词没写输出约定时，真实模型每次都输出缺 type 的 JSON，系统按设计回退
 * 「不筛选照常检索」，带时间词的问题全部不按时间筛。
 * <p>
 * 默认不跑（真实上游、输出有随机性）：只有 KB_REAL_MODEL_TIMEPARSE=1 且进程环境里有
 * DEEPSEEK_API_KEY（对话模型密钥）时才执行，后端门禁（mvnw verify）不跑它。它只测
 * 「系统提示 → 真实模型 → 四项校验」这段管线，不连数据库、不检检索与提示词装配。
 * 时间词表的门是另一件事（单元测试已盖住）：为了让「项目开始到现在记了哪些事」这类
 * 不在默认词表里的问法也走到模型，这里直接拿测试问题本身当词表放行。
 * 失败轮次与最终通过轮次的模型原样回答留档在 backend/src/test/resources/timeparse/real-model-samples.md
 * （提示词再改时拿它对照是往哪个方向坏的）。
 * 密钥只交给进程，不打印、不写进任何文件。
 */
@EnabledIfEnvironmentVariable(named = "KB_REAL_MODEL_TIMEPARSE", matches = "1")
@EnabledIfEnvironmentVariable(named = "DEEPSEEK_API_KEY", matches = ".+")
class TimeParseRealModelTest {

    /** 每个问题连问几次、每次都要命中预期（模型输出有随机性）。 */
    private static final int RUNS_PER_QUESTION = 3;

    private static final Instant NOW = Instant.now();

    /** 测试问题与对应的预期（按顺序一一对应）。 */
    private static final List<String> QUESTIONS = List.of(
            "上周记了什么",
            "上个月的时候联系人是谁",
            "最近有什么安排",
            "项目开始到现在记了哪些事",
            "下周一之后联系人是谁");

    private static final List<java.util.function.Predicate<TimeParseService.Result>> EXPECTATIONS = List.of(
            // 范围
            r -> "range".equals(r.type()),
            // 时间点
            r -> "point".equals(r.type()),
            // 起点或终点不设限的范围
            r -> "range".equals(r.type()) && (r.from() == null || r.to() == null),
            // 起点不设限的范围
            r -> "range".equals(r.type()) && (r.from() == null || r.to() == null),
            // 将来的时间点
            r -> "point".equals(r.type()) && r.at() != null && r.at().isAfter(NOW));

    /** 每问一题建一套真实适配器；watchdogRef 带回看门狗线程池、rawRef 带回模型原样输出，用完关闭。 */
    private static TimeParseService realService(List<ScheduledExecutorService> watchdogRef, List<String> rawRef) {
        DeepSeekProperties deepseek = new DeepSeekProperties(
                "https://api.deepseek.com", System.getenv("DEEPSEEK_API_KEY"), "deepseek-flash", 120, 512, 0.3);
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "deepseek-watchdog-realmodel-test");
            t.setDaemon(true);
            return t;
        });
        watchdogRef.add(watchdog);
        DeepSeekChatAdapter adapter = new DeepSeekChatAdapter(client, deepseek, new ObjectMapper(),
                millis -> Thread.sleep(millis), watchdog);
        // 词表就是测试问题本身：放行词表门，聚焦提示词→模型→校验管线
        RagProperties rag = new RagProperties(true, 10, 5, 0.5, 0.5, 0, true, QUESTIONS);
        // 包一层网关收集模型的原样输出，只进内存
        ChatGateway gateway = (request, listener) -> {
            List<String> parts = new ArrayList<>();
            adapter.stream(request, new ChatStreamListener() {
                @Override
                public void onDelta(String delta) {
                    parts.add(delta);
                    listener.onDelta(delta);
                }

                @Override
                public void onComplete(ChatUsage usage) {
                    listener.onComplete(usage);
                }

                @Override
                public void onError(LlmException error) {
                    listener.onError(error);
                }
            });
            rawRef.add(String.join("", parts));
        };
        return new TimeParseService(gateway, rag);
    }

    @Test
    void realModel_timeQuestions_resolveStably() {
        List<ScheduledExecutorService> watchdogRef = new ArrayList<>();
        List<String> rawRef = new ArrayList<>();
        TimeParseService service = realService(watchdogRef, rawRef);
        List<String> misses = new ArrayList<>();
        try {
            // 顺序问：每题连问 RUNS_PER_QUESTION 次，每次都要命中同一预期
            for (int i = 0; i < QUESTIONS.size(); i++) {
                String question = QUESTIONS.get(i);
                java.util.function.Predicate<TimeParseService.Result> expect = EXPECTATIONS.get(i);
                List<String> seen = new ArrayList<>();
                for (int run = 1; run <= RUNS_PER_QUESTION; run++) {
                    rawRef.clear();
                    TimeParseService.Result result = service.parse(question, List.of(), NOW);
                    boolean hit = expect.test(result);
                    seen.add((hit ? "命中" : "未中") + describe(result) + " 原文=" + rawRef);
                    if (!hit) {
                        misses.add(question + " 第" + run + "次 " + describe(result) + " 原文=" + rawRef);
                    }
                }
                System.out.println("[真实模型] " + question + " ×" + RUNS_PER_QUESTION + " -> " + seen);
            }
        } finally {
            watchdogRef.forEach(ScheduledExecutorService::shutdownNow);
        }
        assertThat(misses).as("未命中明细（含模型原样输出）").isEmpty();
    }

    /** 结果的描述串（类型 + 各字段），用于输出与断言消息，不含任何密钥。 */
    private static String describe(TimeParseService.Result r) {
        if ("point".equals(r.type())) {
            return String.format("point{at=%s}", r.at());
        }
        if ("range".equals(r.type())) {
            return String.format("range{from=%s,to=%s}", r.from(), r.to());
        }
        return "none";
    }
}
