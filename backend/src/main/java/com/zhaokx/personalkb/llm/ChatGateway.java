package com.zhaokx.personalkb.llm;

/**
 * 对话模型网关接口（4.3）。实现方：llm.deepseek（M4）、llm.mock。
 * 以回调方式流式返回增量文本，最后以完整结果收尾。
 */
public interface ChatGateway {

    /**
     * 流式对话。实现必须按序回调 listener：零或多次 onDelta，最后一次 onDelta
     * 之后回调 onComplete；失败时回调 onError 并终止。
     */
    void stream(ChatRequest request, ChatStreamListener listener);
}
