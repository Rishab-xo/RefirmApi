-- Migration V11: Store SHA-256 hex digest of validated staged bytes on upload_sessions.

ALTER TABLE IF EXISTS upload_sessions
    ADD COLUMN IF NOT EXISTS sha256_hash VARCHAR(64);
