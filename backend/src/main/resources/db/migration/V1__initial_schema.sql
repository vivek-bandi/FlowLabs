CREATE TABLE workflows (
    id uuid PRIMARY KEY,
    name text NOT NULL CHECK (length(trim(name)) > 0),
    revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    definition jsonb NOT NULL CHECK (jsonb_typeof(definition) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX workflows_modified ON workflows(updated_at DESC, id DESC);

CREATE TABLE simulation_runs (
    id uuid PRIMARY KEY,
    workflow_id uuid NOT NULL,
    workflow_revision bigint NOT NULL CHECK (workflow_revision > 0),
    workflow_name text NOT NULL,
    definition_snapshot jsonb NOT NULL CHECK (jsonb_typeof(definition_snapshot) = 'object'),
    engine_version text NOT NULL,
    input jsonb NOT NULL CHECK (jsonb_typeof(input) = 'object'),
    fail_action_id text,
    status text NOT NULL CHECK (status IN ('succeeded','failed')),
    virtual_duration_ms bigint NOT NULL CHECK (virtual_duration_ms >= 0),
    trace jsonb NOT NULL CHECK (jsonb_typeof(trace) = 'array'),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX runs_created ON simulation_runs(created_at DESC, id DESC);
CREATE INDEX runs_by_workflow ON simulation_runs(workflow_id, created_at DESC, id DESC);
GRANT USAGE ON SCHEMA public TO flowlab_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON workflows TO flowlab_app;
GRANT SELECT, INSERT ON simulation_runs TO flowlab_app;
