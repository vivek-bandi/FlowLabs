ALTER TABLE simulation_runs
    ADD COLUMN trace_format_version smallint NOT NULL DEFAULT 1,
    ADD CONSTRAINT run_format_consistent CHECK (
        (engine_version = '1' AND trace_format_version = 1 AND definition_snapshot @> '{"schemaVersion":1}') OR
        (engine_version = '2' AND trace_format_version = 2 AND definition_snapshot @> '{"schemaVersion":2}')
    );
