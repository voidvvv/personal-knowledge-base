package com.zhaokx.personalkb.llm;

/**
 * 对话模型网关接口（4.3）。实现方：llm.deepseek（M4）、llm.mock。
 * 以回调方式流式返回增量文本，最后以完整结果收尾。
 */
public interface ChatGateway {

    /**
     * 流式对话（阻塞直到流结束）。实现必须按序回调 listener：onStart 一次，
     * 零或多次 onDelta，最后一次 onDelta 之后回调 onComplete；失败时回调 onError 并终止。
     * onStart 可能先于连接上游触发，携带的句柄可让调用方停止读取上游（8.3 ABORTED）。
     */
    void stream(ChatRequest request, ChatStreamListener listener);
}
