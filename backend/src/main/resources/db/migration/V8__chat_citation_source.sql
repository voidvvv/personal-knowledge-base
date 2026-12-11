-- v3 备忘（17.2.4/17.2.5）：引用快照加两个可空列——来源类型与记录时间（或入库时间）。
-- 老引用两列为空，读取方按文档处理（17.2.4）。不设指向文档的外键（6.2 快照是冻结数据）。
ALTER TABLE chat_citation ADD COLUMN source_type varchar(8);
ALTER TABLE chat_citation ADD COLUMN recorded_at timestamptz;
