-- Manual, reversible consolidation. Neither document nor any file/chunk is deleted.
ALTER TABLE kb_document ADD COLUMN alias_of uuid REFERENCES kb_document(id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE kb_document ADD CONSTRAINT ck_file_alias CHECK (
    alias_of IS NULL OR (source_type = 'UPLOAD' AND alias_of <> id AND status = 'READY')
);
CREATE INDEX kb_file_alias_target ON kb_document(alias_of) WHERE alias_of IS NOT NULL;
CREATE TABLE kb_file_alias_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    category_id uuid NOT NULL REFERENCES kb_category(id) ON DELETE CASCADE,
    primary_document uuid NOT NULL,
    secondary_document uuid NOT NULL,
    primary_revision integer NOT NULL,
    secondary_revision integer NOT NULL,
    merged boolean NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX file_alias_history ON kb_file_alias_event(category_id, primary_document, secondary_document);
