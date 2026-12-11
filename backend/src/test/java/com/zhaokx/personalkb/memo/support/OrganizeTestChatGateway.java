package com.zhaokx.personalkb.memo.support;

import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatUsage;
import com.zhaokx.personalkb.llm.LlmException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 17.8 集成测试用的可编排对话网关：记录调用与请求，按测试设定返回 JSON 或失败。
 * 整理建议是这批测试里唯一的对话模型调用（不跑网页对话/改写/时间解析）。
 */
public final class OrganizeTestChatGateway implements ChatGateway {

    public final AtomicInteger calls = new AtomicInteger();
    public final List<ChatRequest> requests = new CopyOnWriteArrayList<>();
    public final AtomicReference<String> answer = new AtomicReference<>(
            "{\"kind\":null,\"validity\":null,\"supersede\":null}");
    public final AtomicReference<LlmException> nextError = new AtomicReference<>();

    public void reset() {
        calls.set(0);
        requests.clear();
        answer.set("{\"kind\":null,\"validity\":null,\"supersede\":null}");
        nextError.set(null);
    }

    @Override
    public void stream(ChatRequest request, ChatStreamListener listener) {
        calls.incrementAndGet();
        requests.add(request);
        LlmException error = nextError.getAndSet(null);
        if (error != null) {
            listener.onError(error);
            return;
        }
        String content = answer.get();
        listener.onDelta(content);
        listener.onComplete(new ChatUsage(10, content.length(), "stop"));
    }

    /** 最后一条用户消息（整理提示里带备忘正文与候选）。 */
    public String lastUserMessage() {
        if (requests.isEmpty()) {
            return "";
        }
        ChatRequest request = requests.get(requests.size() - 1);
        return request.turns().stream()
                .filter(turn -> turn.role() == com.zhaokx.personalkb.llm.ChatTurn.Role.USER)
                .reduce((first, second) -> second)
                .map(turn -> turn.content())
                .orElse("");
    }
}
