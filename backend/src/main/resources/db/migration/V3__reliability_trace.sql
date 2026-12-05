ALTER TABLE simulation_runs DROP CONSTRAINT run_format_consistent,
    ADD CONSTRAINT run_format_consistent CHECK (
        trace_format_version IN (1, 2, 3)
        AND engine_version = trace_format_version::text
        AND definition_snapshot @> jsonb_build_object('schemaVersion', trace_format_version)
    );
