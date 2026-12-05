-- Migration V2: Pillar 1 Async Hybrid OCR Quota Ledger, Stale Job Tracking & Hybrid Page Search
-- Note: Protect 403 MB Neon footprint — DO NOT create an HNSW vector index on workspace_document_pages.

CREATE TABLE IF NOT EXISTS ocr_quota_ledger (
    year_month VARCHAR(7) NOT NULL,
    provider   VARCHAR(32) NOT NULL,
    pages_used INTEGER NOT NULL DEFAULT 0 CHECK (pages_used >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (year_month, provider)
);

ALTER TABLE IF EXISTS workspace_documents
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW();

-- Drop any legacy CHECK constraint(s) on workspace_documents.ingestion_status so UPLOADING and FAILED are allowed cleanly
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
                'FAILED_UNSUPPORTED_FORMAT'
            ));
    END IF;
END $$;

ALTER TABLE IF EXISTS workspace_document_pages
    ADD COLUMN IF NOT EXISTS search_vector tsvector GENERATED ALWAYS AS (to_tsvector('english', coalesce(page_markdown, ''))) STORED;

ALTER TABLE IF EXISTS workspace_document_pages
    ADD COLUMN IF NOT EXISTS embedding halfvec(512);

CREATE INDEX IF NOT EXISTS idx_wdp_search_vector_gin
    ON workspace_document_pages USING GIN (search_vector);

CREATE INDEX IF NOT EXISTS idx_page_workspace_doc
    ON workspace_document_pages (workspace_id, document_id);
