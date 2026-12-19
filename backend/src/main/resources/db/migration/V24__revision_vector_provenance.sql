-- Null for legacy or unpinned pipelines. Never assume compatibility from dimensions alone.
ALTER TABLE kb_file_revision ADD COLUMN vector_pipeline text;
ALTER TABLE kb_file_revision ADD COLUMN reused_chunks integer NOT NULL DEFAULT 0 CHECK (reused_chunks >= 0);
