package com.zhaokx.personalkb.llm;

/**
 * 流式对话回调。onDelta 顺序调用；onComplete 恰好一次收尾；
 * 出错时只回调 onError，此后不再有其他回调。
 */
public interface ChatStreamListener {

    /** 收到一个增量文本片段。 */
    void onDelta(String delta);

    /** 流正常结束，携带用量统计。 */
    void onComplete(ChatUsage usage);

    /** 流失败，错误码来自 7.3 的 LLM_*。 */
    void onError(LlmException error);
}
