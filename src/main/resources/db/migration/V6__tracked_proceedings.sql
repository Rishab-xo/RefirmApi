CREATE TABLE IF NOT EXISTS tracked_proceedings (
    id uuid PRIMARY KEY,
    owner varchar(255) NOT NULL,
    workspace_id uuid REFERENCES legal_workspaces(workspace_id) ON DELETE SET NULL,
    version bigint NOT NULL,
    updated_at timestamptz,
    details jsonb NOT NULL,
    history jsonb NOT NULL,
    deadlines jsonb NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_proceeding_owner ON tracked_proceedings(owner);
