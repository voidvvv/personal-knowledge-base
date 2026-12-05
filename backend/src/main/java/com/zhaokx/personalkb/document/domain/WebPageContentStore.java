package com.zhaokx.personalkb.document.domain;

import java.util.Optional;
import java.util.UUID;

/**
 * 网页正文块的存取（M3）：webingest 在提交时写入抽取结果，
 * document 入库 Worker 对 WEB 文档从这里读回（document 不依赖 webingest，4.2）。
 */
public interface WebPageContentStore {

    void save(UUID documentId, ParsedDocument parsed);

    Optional<ParsedDocument> find(UUID documentId);
}
