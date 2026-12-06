CREATE TABLE workflow_revisions (
    workflow_id uuid NOT NULL, revision bigint NOT NULL CHECK (revision > 0),
    name text NOT NULL, definition jsonb NOT NULL,
    PRIMARY KEY(workflow_id, revision)
);
INSERT INTO workflow_revisions SELECT id,revision,name,definition FROM workflows;
INSERT INTO workflow_revisions
SELECT DISTINCT ON (workflow_id,workflow_revision) workflow_id,workflow_revision,workflow_name,definition_snapshot
FROM simulation_runs ORDER BY workflow_id,workflow_revision,created_at,id
ON CONFLICT DO NOTHING;

CREATE FUNCTION capture_workflow_revision() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    INSERT INTO public.workflow_revisions VALUES (NEW.id,NEW.revision,NEW.name,NEW.definition);
    RETURN NEW;
END;
$$;
CREATE TRIGGER workflow_revision AFTER INSERT OR UPDATE ON workflows
FOR EACH ROW EXECUTE FUNCTION capture_workflow_revision();

CREATE TABLE scenario_revisions (
    id uuid NOT NULL, revision bigint NOT NULL CHECK (revision > 0), workflow_id uuid NOT NULL,
    name text NOT NULL, rules jsonb NOT NULL CHECK (jsonb_typeof(rules)='array'),
    deleted boolean NOT NULL DEFAULT false, PRIMARY KEY(id,revision)
);
CREATE INDEX scenario_workflow ON scenario_revisions(workflow_id,id,revision DESC);
ALTER TABLE simulation_runs ADD COLUMN experiment jsonb
    CHECK (experiment IS NULL OR (engine_version='3' AND jsonb_typeof(experiment)='object'));
GRANT SELECT ON workflow_revisions TO flowlab_app;
GRANT SELECT,INSERT ON scenario_revisions TO flowlab_app;
