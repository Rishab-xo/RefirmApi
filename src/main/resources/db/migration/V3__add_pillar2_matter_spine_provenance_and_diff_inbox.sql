-- Migration V3: Pillar 2 Unified Matter Spine, Context Notes, Snapshot Provenance & Diff Inbox

ALTER TABLE IF EXISTS legal_workspaces
    ADD COLUMN IF NOT EXISTS entry_path VARCHAR(32),
    ADD COLUMN IF NOT EXISTS output_goal VARCHAR(32),
    ADD COLUMN IF NOT EXISTS cnr_number VARCHAR(64),
    ADD COLUMN IF NOT EXISTS court_name VARCHAR(255),
    ADD COLUMN IF NOT EXISTS case_number VARCHAR(128),
    ADD COLUMN IF NOT EXISTS next_hearing_date DATE,
    ADD COLUMN IF NOT EXISTS litigation_stage VARCHAR(64),
    ADD COLUMN IF NOT EXISTS metadata_source VARCHAR(32);

ALTER TABLE IF EXISTS workspace_documents
    ADD COLUMN IF NOT EXISTS extracted_facts_snapshot JSONB;

CREATE TABLE IF NOT EXISTS workspace_context_notes (
    note_id            UUID PRIMARY KEY,
    workspace_id       UUID NOT NULL,
    clerk_user_id      VARCHAR(128) NOT NULL,
    category           VARCHAR(32) NOT NULL DEFAULT 'GENERAL',
    content            TEXT NOT NULL,
    pinned_to_drafting BOOLEAN NOT NULL DEFAULT TRUE,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_wcn_workspace_created
    ON workspace_context_notes (workspace_id, created_at DESC);

CREATE TABLE IF NOT EXISTS workspace_fact_proposals (
    proposal_id            UUID PRIMARY KEY,
    workspace_id           UUID NOT NULL,
    clerk_user_id          VARCHAR(128) NOT NULL,
    source_document_id     UUID,
    source_file_name       VARCHAR(255),
    source_page            INTEGER,
    source_excerpt         TEXT,
    field_key              VARCHAR(64) NOT NULL,
    proposal_type          VARCHAR(32) NOT NULL,
    current_value_json     JSONB,
    proposed_value_json    JSONB NOT NULL,
    normalized_fingerprint VARCHAR(255) NOT NULL,
    status                 VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    created_at             TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    resolved_at            TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_wfp_ws_status
    ON workspace_fact_proposals (workspace_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_wfp_dedup
    ON workspace_fact_proposals (workspace_id, field_key, normalized_fingerprint);
