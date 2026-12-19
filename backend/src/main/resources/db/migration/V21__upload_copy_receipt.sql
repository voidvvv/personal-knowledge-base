-- Independent copies require a fresh intent. Keep a tombstone after document deletion.
CREATE TABLE kb_upload_copy_receipt (
    category_id uuid NOT NULL REFERENCES kb_category(id) ON DELETE CASCADE,
    request_id uuid NOT NULL,
    fingerprint char(64) NOT NULL,
    document_id uuid REFERENCES kb_document(id) ON DELETE SET NULL,
    PRIMARY KEY (category_id, request_id)
);
CREATE INDEX kb_upload_copy_document ON kb_upload_copy_receipt(document_id);
CREATE INDEX kb_upload_name ON kb_document(category_id, file_name) WHERE source_type = 'UPLOAD';
CREATE INDEX kb_upload_digest ON kb_document(category_id, content_sha256) WHERE source_type = 'UPLOAD';
