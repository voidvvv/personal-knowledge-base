package com.zhaokx.personalkb.chat.application;

import com.zhaokx.personalkb.chat.domain.RetrievedChunk;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.llm.ChatUsage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 7.7 流输出的抽象：SSE 模式写给 SseEmitter，非流式模式（?stream=false）只收集。
 * 事件顺序固定：sources → 若干 delta → done 或 error。
 */
public interface ChatSink {

    /**
     * 检索完成后、调用模型之前发一次；没有命中也发空数组。
     * 17.6.6：timeFilter 非空时多带一个可选字段，写明解析出的时间点/范围与换算后的起止；
     * 没有解析出时间（或解析失败）时为 null，事件里不出现这个字段。
     */
    void sendSources(List<RetrievedChunk> sources, TimeFilter timeFilter);

    void sendDelta(String text, UUID messageId);

    /** 正常结束：结束原因、是否截断（finish_reason=length）、用量。 */
    void sendDone(UUID messageId, ChatUsage usage, String requestId);

    void sendError(ErrorCode code, String message, String requestId);

    /** 流结束（终态事件之后）关闭输出；对已断开的连接是空操作。 */
    void complete();

    /** 用户断开或停止后为 false：编排服务跳过后续发送并按 ABORTED 落库。 */
    boolean isActive();

    /** 注册用户断开时要执行的动作（停止上游）；注册时已断开则立即执行。 */
    void onAbort(Runnable action);

    /**
     * 17.6.6 / docs/05 §2.5 sources 事件的可选字段：type=point/range/none；
     * point 带 at，range 带 from/to（换算成世界时后的起止，ISO-8601）。
     * field=recorded/valid/event/unknown 写明按哪个口径筛；status=OK/FAILED 区分
     * 「没有时间意图」（事件里不出现该字段）与「解析失败」（字段出现且 status=FAILED）。
     */
    record TimeFilter(String type, Instant at, Instant from, Instant to, String field, String status) {
    }
}
