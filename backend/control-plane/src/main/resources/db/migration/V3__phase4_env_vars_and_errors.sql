CREATE TABLE project_env_vars (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    key VARCHAR(255) NOT NULL,
    encrypted_value TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_project_env_vars_project_key UNIQUE (project_id, key)
);

CREATE INDEX idx_project_env_vars_project_id ON project_env_vars (project_id);

ALTER TABLE deployments
    ADD COLUMN error_message TEXT;
