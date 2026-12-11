package com.zhaokx.personalkb.document.domain;

import java.util.UUID;

/**
 * 17.8.1 入库完成事件：备忘的向量化在一个事务里置为 READY 时同步发出（同一个事务内），
 * 由 memo 模块的整理建议监听器在提交前把 organize_status 置为 PENDING、提交后再入队。
 *
 * <p>document 模块不依赖 memo 模块，所以用事件解耦。M6 图片识别完成、重新向量化置 READY 后
 * 也发同一个事件；识别文字本身由 M6 负责，不影响本事件的形状。
 */
public record MemoReadyEvent(UUID documentId, UUID categoryId, int version, int ingestRevision) {
}
