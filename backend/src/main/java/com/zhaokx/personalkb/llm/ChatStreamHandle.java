package com.zhaokx.personalkb.llm;

/**
 * 流式对话的取消句柄：调用方（会话模块）在用户断开时调用 cancel()，
 * 实现方应尽快停止读取上游（关闭响应流）。流已结束时 cancel 是空操作，可重复调用。
 */
public interface ChatStreamHandle {

    /** 请求停止读取上游；可安全地重复调用。 */
    void cancel();
}
