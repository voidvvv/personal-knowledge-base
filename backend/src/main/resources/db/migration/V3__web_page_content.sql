-- M3 网页采集：抽取后的正文块（8.2 提取阶段落库，后台 Worker 的 WEB 分支读取）。
-- 文档删除时级联清理；文档元数据仍在 kb_document（source_url/final_url/content_sha256）。
CREATE TABLE kb_web_page_content (
    document_id uuid         NOT NULL,
    blocks_json text         NOT NULL,
    fetched_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_web_page_content PRIMARY KEY (document_id),
    CONSTRAINT fk_web_page_content_document FOREIGN KEY (document_id)
        REFERENCES kb_document (id) ON DELETE CASCADE
);
