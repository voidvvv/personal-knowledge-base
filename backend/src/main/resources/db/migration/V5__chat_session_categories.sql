-- v2 16.11 对话页多选知识库（主应用）：会话与知识库由"单值非空外键"改为
-- 1–10 个绑定（关联表方案）。本脚本做六件事（前五件照 16.11 原文 SQL）：
-- 1) 建关联表 chat_session_category，两侧都是级联外键：
--    删知识库 → 级联删绑定行（会话保留、检索范围收窄）；删会话 → 级联删绑定行。
-- 2) 存量会话的单选绑定搬进关联表。
-- 3) chat_session 去掉单值 category_id 列与其旧索引。
-- 4) 供多选检索的关联表反向索引。
-- 5) chat_citation 引用快照补 category_name 可空列（16.11 引用库名行：V5 内加列）；
--    存量引用该列为 NULL，界面不显示库名徽标。
CREATE TABLE chat_session_category (
    session_id  uuid NOT NULL,
    category_id uuid NOT NULL,
    CONSTRAINT pk_ssc PRIMARY KEY (session_id, category_id),
    CONSTRAINT fk_ssc_session FOREIGN KEY (session_id)
        REFERENCES chat_session (id) ON DELETE CASCADE,
    CONSTRAINT fk_ssc_category FOREIGN KEY (category_id)
        REFERENCES kb_category (id) ON DELETE CASCADE
);

INSERT INTO chat_session_category (session_id, category_id)
    SELECT id, category_id FROM chat_session WHERE category_id IS NOT NULL;

ALTER TABLE chat_session DROP COLUMN category_id;

DROP INDEX IF EXISTS idx_session_category_updated;

CREATE INDEX idx_ssc_category ON chat_session_category (category_id);

ALTER TABLE chat_citation ADD COLUMN category_name varchar(64);
