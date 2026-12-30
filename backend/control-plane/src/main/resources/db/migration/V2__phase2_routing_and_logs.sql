ALTER TABLE projects
    ADD COLUMN subdomain VARCHAR(100),
    ADD COLUMN health_check_path VARCHAR(255) NOT NULL DEFAULT '/',
    ADD COLUMN deployx_config_json TEXT;

UPDATE projects
SET subdomain = COALESCE(
    NULLIF(
        REGEXP_REPLACE(
            REGEXP_REPLACE(LOWER(name), '[^a-z0-9-]+', '-', 'g'),
            '^-+|-+$',
            '',
            'g'
        ),
        ''
    ),
    'app-' || SUBSTRING(id::text, 1, 8)
);

ALTER TABLE projects
    ALTER COLUMN subdomain SET NOT NULL,
    ADD CONSTRAINT uq_projects_subdomain UNIQUE (subdomain);

ALTER TABLE deployments
    ADD COLUMN active_host_port INT;

CREATE TABLE build_logs (
    id BIGSERIAL PRIMARY KEY,
    deployment_id UUID NOT NULL REFERENCES deployments(id) ON DELETE CASCADE,
    sequence INT NOT NULL,
    message TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_build_logs_deployment_sequence UNIQUE (deployment_id, sequence)
);

CREATE INDEX idx_build_logs_deployment_seq ON build_logs (deployment_id, sequence);
