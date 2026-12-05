package com.zhaokx.personalkb.chat.api;

/**
 * 7.7 发送问题请求体：question 必填、1–CHAT_MAX_QUESTION_CHARS 字符。
 */
public record ChatQuestionRequest(String question) {
}
