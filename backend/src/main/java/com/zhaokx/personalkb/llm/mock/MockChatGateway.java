package com.zhaokx.personalkb.llm.mock;

import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.ChatRequest;
import com.zhaokx.personalkb.llm.ChatStreamListener;
import com.zhaokx.personalkb.llm.ChatTurn;
import com.zhaokx.personalkb.llm.ChatUsage;

/**
 * 假对话模型：回显最后一条用户消息并流式回调，结尾固定提示。
 * 回调顺序与真实适配器一致（M4 用真实适配器替换）。
 */
public final class MockChatGateway implements ChatGateway {

    private static final String SUFFIX = "（mock 占位回答：当前是 mock profile，未调用真实模型。）";

    @Override
    public void stream(ChatRequest request, ChatStreamListener listener) {
        String question = lastUserContent(request);
        String answer = question.isBlank() ? "请提供问题内容。" : "收到问题：" + question + SUFFIX;
        int chunkSize = 16;
        for (int i = 0; i < answer.length(); i += chunkSize) {
            listener.onDelta(answer.substring(i, Math.min(answer.length(), i + chunkSize)));
        }
        listener.onComplete(new ChatUsage(question.length(), answer.length()));
    }

    private String lastUserContent(ChatRequest request) {
        return request.turns().stream()
                .filter(turn -> turn.role() == ChatTurn.Role.USER)
                .reduce((first, second) -> second)
                .map(ChatTurn::content)
                .orElse("");
    }
}
