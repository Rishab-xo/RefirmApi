-- Migration V3: Remove obsolete legacy r2_url column from legal_precedent_index.
-- Keeps r2_object_key intact as the logical storage key for S3 primary + temporary R2 fallback.
ALTER TABLE IF EXISTS legal_precedent_index
    DROP COLUMN IF EXISTS r2_url;
