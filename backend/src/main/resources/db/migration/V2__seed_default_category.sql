-- P1（需求 FR-A5 / 技术方案 13.1 v1.1 第 6 条）：全新数据库预置一个"默认知识库"。
-- 幂等性靠固定 UUID 主键：Flyway 保证本脚本只执行一次，重复执行不会发生。
INSERT INTO kb_category (id, name, description, version)
VALUES ('7e9a4c1e-8b2d-4f3a-9c5e-1d2f3a4b5c6d', '默认知识库', NULL, 0);
