package com.zhaokx.personalkb.chat.domain;

/**
 * 6.3 chat_message.status：完成、被中断（已生成的部分保留）、出错。
 */
public enum MessageStatus { COMPLETE, ABORTED, ERROR }
