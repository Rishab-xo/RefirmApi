-- Migration V5: Pillar 3B Nullable template_id (Blank & DOCX-imported drafts), R2 source archive key,
-- and idempotent normalization of any legacy enum alias strings before JPA @Enumerated(EnumType.STRING) loads.

ALTER TABLE IF EXISTS workspace_drafts
    ALTER COLUMN template_id DROP NOT NULL;

ALTER TABLE IF EXISTS workspace_drafts
    ADD COLUMN IF NOT EXISTS source_storage_object_key VARCHAR(512);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'workspace_drafts') THEN
        UPDATE workspace_drafts
        SET court_format_profile = CASE court_format_profile
            WHEN 'SUPREME_COURT_AOR' THEN 'SC_A4'
            WHEN 'HIGH_COURT' THEN 'HC_A4'
            WHEN 'HIGH_COURT_LEGAL' THEN 'HC_LEGAL'
            ELSE court_format_profile
        END
        WHERE court_format_profile IN ('SUPREME_COURT_AOR', 'HIGH_COURT', 'HIGH_COURT_LEGAL');

        UPDATE workspace_drafts
        SET source_type = 'IMPORTED_DOCX'
        WHERE source_type = 'DOCX_IMPORT';
    END IF;
END $$;
