-- Migration V4: Pillar 3A Drafting v2 DocumentBlocks, Source Tracking, Async Population & Health Audit

ALTER TABLE IF EXISTS workspace_drafts
    ADD COLUMN IF NOT EXISTS document_blocks JSONB,
    ADD COLUMN IF NOT EXISTS source_type VARCHAR(32) NOT NULL DEFAULT 'TEMPLATE',
    ADD COLUMN IF NOT EXISTS court_format_profile VARCHAR(32) NOT NULL DEFAULT 'DISTRICT_STANDARD',
    ADD COLUMN IF NOT EXISTS population_status VARCHAR(24) NOT NULL DEFAULT 'IDLE',
    ADD COLUMN IF NOT EXISTS population_error TEXT,
    ADD COLUMN IF NOT EXISTS source_fact_ledger_version INTEGER,
    ADD COLUMN IF NOT EXISTS source_argument_sheet_version INTEGER,
    ADD COLUMN IF NOT EXISTS verification_report JSONB;

CREATE INDEX IF NOT EXISTS idx_wd_pop_status_updated
    ON workspace_drafts (population_status, updated_at);
