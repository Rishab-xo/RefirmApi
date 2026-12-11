-- Migration V10: Link workspace_documents to upload_sessions via nullable upload_session_id.
-- Preserves all existing rows and does not alter existing document states or keys.

ALTER TABLE IF EXISTS workspace_documents
    ADD COLUMN IF NOT EXISTS upload_session_id UUID;

CREATE INDEX IF NOT EXISTS idx_doc_upload_session_id
    ON workspace_documents (upload_session_id)
    WHERE upload_session_id IS NOT NULL;
