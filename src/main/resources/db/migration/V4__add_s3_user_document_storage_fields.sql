-- Migration V4: Extend workspace_documents for AWS S3 user-specific document storage,
-- optional Matter/workspace association (workspace_id nullable), and soft deletion tracking.
-- Note: workspace_document_pages.workspace_id intentionally remains NOT NULL because
-- independent documents (workspace_id IS NULL) are stored in S3 without entering the
-- workspace-scoped OCR/page-extraction pipeline.

ALTER TABLE IF EXISTS workspace_documents
    ALTER COLUMN workspace_id DROP NOT NULL;

ALTER TABLE IF EXISTS workspace_documents
    ADD COLUMN IF NOT EXISTS mime_type VARCHAR(150);

ALTER TABLE IF EXISTS workspace_documents
    ADD COLUMN IF NOT EXISTS file_size_bytes BIGINT;

ALTER TABLE IF EXISTS workspace_documents
    ADD COLUMN IF NOT EXISTS storage_bucket VARCHAR(255);

ALTER TABLE IF EXISTS workspace_documents
    ADD COLUMN IF NOT EXISTS deleted_at TIMESTAMPTZ;

ALTER TABLE IF EXISTS workspace_documents
    ADD COLUMN IF NOT EXISTS storage_delete_pending BOOLEAN NOT NULL DEFAULT FALSE;

-- Drop any existing CHECK constraint(s) on workspace_documents.ingestion_status and recreate with DELETED
DO $$
DECLARE
    constraint_rec RECORD;
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = 'public' AND table_name = 'workspace_documents') THEN
        FOR constraint_rec IN
            SELECT conname
            FROM pg_constraint
            WHERE conrelid = 'workspace_documents'::regclass
              AND contype = 'c'
              AND pg_get_constraintdef(oid) ILIKE '%ingestion_status%'
        LOOP
            EXECUTE format('ALTER TABLE workspace_documents DROP CONSTRAINT IF EXISTS %I', constraint_rec.conname);
        END LOOP;

        ALTER TABLE workspace_documents
            ADD CONSTRAINT chk_workspace_documents_ingestion_status
            CHECK (ingestion_status IN (
                'UPLOADING',
                'PENDING',
                'PROCESSING',
                'READY',
                'READY_WITH_WARNINGS',
                'FAILED',
                'FAILED_LOW_QUALITY',
                'FAILED_EMPTY_FILE',
                'FAILED_PASSWORD_PROTECTED',
                'FAILED_CORRUPTED',
                'FAILED_UNSUPPORTED_FORMAT',
                'DELETED'
            ));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_doc_user_active_created
    ON workspace_documents (clerk_user_id, deleted_at, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_doc_workspace_user_active
    ON workspace_documents (workspace_id, clerk_user_id, deleted_at);

CREATE INDEX IF NOT EXISTS idx_doc_storage_delete_pending
    ON workspace_documents (storage_delete_pending)
    WHERE storage_delete_pending = TRUE;
