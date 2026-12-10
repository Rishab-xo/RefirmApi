-- Migration V9: Create upload_sessions table for universal staged S3 upload tracking.
-- Does not alter workspace_documents or any existing Neon document/ingestion tables.

CREATE TABLE IF NOT EXISTS upload_sessions (
    upload_session_id       UUID PRIMARY KEY,
    clerk_user_id           VARCHAR(128) NOT NULL,
    original_filename       VARCHAR(255) NOT NULL,
    content_type            VARCHAR(150) NOT NULL,
    expected_content_length BIGINT NOT NULL,
    staging_key             VARCHAR(512) NOT NULL,
    permanent_key           VARCHAR(512),
    actual_content_length   BIGINT,
    actual_content_type     VARCHAR(150),
    etag                    VARCHAR(128),
    status                  VARCHAR(32) NOT NULL,
    rejection_code          VARCHAR(64),
    rejection_message       VARCHAR(500),
    staging_cleanup_pending BOOLEAN NOT NULL DEFAULT FALSE,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at              TIMESTAMPTZ NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_upload_sessions_user_status
    ON upload_sessions (clerk_user_id, status);

CREATE INDEX IF NOT EXISTS idx_upload_sessions_expires_at
    ON upload_sessions (expires_at);

CREATE INDEX IF NOT EXISTS idx_upload_sessions_cleanup_pending
    ON upload_sessions (staging_cleanup_pending)
    WHERE staging_cleanup_pending = TRUE;
