ALTER TABLE kb_file_attempt DROP CONSTRAINT kb_file_attempt_state_check,
    ADD CHECK (state IN ('BUILDING','FAILED','PUBLISHED','UNCHANGED','CANCELLED')),
    ADD COLUMN payload_ready boolean NOT NULL DEFAULT false,
    ADD COLUMN lease uuid NOT NULL DEFAULT gen_random_uuid(),
    ADD COLUMN claims integer NOT NULL DEFAULT 1;
CREATE INDEX file_attempt_dispatch ON kb_file_attempt(expires_at) WHERE state = 'BUILDING';
CREATE TABLE kb_revision_control (
    singleton boolean PRIMARY KEY CHECK (singleton),
    paused boolean NOT NULL
);
INSERT INTO kb_revision_control VALUES (true, false);

-- Only future explicit hard deletes. No historical sweep or inference from missing rows.
CREATE FUNCTION scrub_deleted_upload() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE chat_message SET content = '', error_message = NULL
    WHERE role = 'ASSISTANT' AND id IN
        (SELECT message_id FROM chat_citation WHERE document_id = OLD.id);
    UPDATE chat_citation SET content = '', document_title = '已删除的文件', category_name = NULL,
        recorded_at = NULL, source_type = 'UPLOAD'
    WHERE document_id = OLD.id;
    RETURN OLD;
END $$;
CREATE TRIGGER upload_citation_cleanup BEFORE DELETE ON kb_document
    FOR EACH ROW WHEN (OLD.source_type = 'UPLOAD') EXECUTE FUNCTION scrub_deleted_upload();
