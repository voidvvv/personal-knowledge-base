package com.zhaokx.personalkb.llm;

/**
 * 流式对话回调。onStart 恰好一次（可能早于任何数据）；onDelta 顺序调用；
 * onComplete 恰好一次收尾；出错时只回调 onError，此后不再有其他回调。
 */
public interface ChatStreamListener {

    /** 流开始时回调一次，携带取消句柄；调用方保存它以便用户断开时停止上游。 */
    default void onStart(ChatStreamHandle handle) {
    }

    /** 收到一个增量文本片段。 */
    void onDelta(String delta);

    /** 流正常结束，携带用量统计与结束原因。 */
    void onComplete(ChatUsage usage);

    /** 流失败，错误码来自 7.3 的 LLM_*。 */
    void onError(LlmException error);
}
