package com.zhaokx.personalkb.document.domain;

import java.util.UUID;

/**
 * A1（M2 评审）：处理者在处理过程中失去了文档的处理权（文档被巡检重置或被其他
 * 处理者重新认领）。属于正常的中止路径，不是失败：文档保持当前状态（PENDING，
 * 由巡检稍后重新入队；或由新处理者继续），旧处理者静默放弃后续写入。
 */
public class ProcessingAbandonedException extends RuntimeException {

    public ProcessingAbandonedException(UUID documentId) {
        super("文档 " + documentId + " 已被巡检重置或被其他处理者认领，本次处理放弃写入");
    }
}
