package com.zhaokx.personalkb.memo.domain;

import java.util.UUID;

/**
 * 里程碑六：一条备忘的图片识别任务入队请求。由写事务在提交后发布
 * （新增图片、重新打开开关、手动重试），由识别 Worker 接收并排队。
 * 放在 domain 是为了让 memo 内部的生产者与 Worker 不互相直接依赖。
 */
public record MemoImageRecognitionRequestedEvent(UUID documentId) {
}
