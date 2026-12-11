package com.zhaokx.personalkb.memo.application;

import java.util.UUID;

/**
 * 17.8.1 整理任务：一条备忘在某个版本、某个入库代号上 READY 后排队执行。
 * version 是防「后台晚到、编辑/重新发布、删除、重复任务覆盖当前版本」的守卫：
 * 结果落库时条件更新 d.version = version。
 */
public record MemoOrganizeJob(UUID documentId, int version, int ingestRevision) {

    public String key() {
        return documentId + ":" + version + ":" + ingestRevision;
    }
}
