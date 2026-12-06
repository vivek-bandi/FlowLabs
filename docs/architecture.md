# V0.1 architecture

## Product boundary

A single engineer runs FlowLab locally to design a graph, exercise a scenario and explain the resulting path. The first application increment opens an editable payment workflow and lets the engineer inspect the observed authorization decision or force an authorization failure. The name, layout and evidence for that run must remain readable after edits or deletion.

Use a React, strict TypeScript and Vite frontend with a React Flow canvas. A small library opens an editable copy of the example. The editor owns an unsaved domain document, validates connections for immediate feedback and shows field-level issues from the server. Save explicitly. On Run, save any dirty draft first, then submit the returned revision. Keep the draft on a failed save or revision conflict. The result view shares the canvas renderer, highlights the executed edges and shows the selected node's evidence and virtual duration. A direct run link reloads its stored snapshot.

## Modules and ownership

Use one Java 21 Spring Boot application built with Maven. The workflow feature owns drafts, graph types and validation. The simulation feature consumes validated snapshots through plain Java functions and returns ordered events. The runs feature owns idempotent submission, the database transaction and snapshot reads. The examples feature supplies versioned synthetic source documents. The engine cannot reach a controller, database, system clock, network client or script evaluator.

The API document defines the public JSON shapes. Store the graph in its domain format and adapt it to React Flow at the frontend boundary. Share fixtures across languages. Initial API tooling consists of a checked-in OpenAPI document and contract checks. Commit frontend and backend dependency locks or wrappers when their respective modules arrive.

## Persistence and invariants

Introduce PostgreSQL through Docker Compose with one Flyway migration, `V1__initial_schema.sql`, when the persistence increment lands. The first schema has two tables.

| Table | Fields and constraints |
| --- | --- |
| `workflows` | `id uuid` primary key, nonblank `name text`, `revision bigint` positive and initially 1, `definition jsonb` object, `created_at` and `updated_at timestamptz`. All fields required. Update by ID and expected revision in one transaction, incrementing the revision once per accepted save. |
| `simulation_runs` | `id uuid` primary key, `workflow_id uuid`, `workflow_revision bigint` positive, `workflow_name text`, `definition_snapshot jsonb` object, `engine_version text`, `input jsonb` object, optional `fail_action_id text`, `status text` constrained to succeeded/failed, `virtual_duration_ms bigint` nonnegative, `trace jsonb` array, `created_at timestamptz`. Only `fail_action_id` is nullable. |

Index workflows by update time and ID and runs by creation time and ID, with an additional run index on workflow ID and creation time. Use descending time and ID for library ordering. The run's workflow ID is historical provenance. A physical deletion removes the current workflow only. Capturing the snapshot under a row lock establishes that the source existed at submission. Run rows support insert and read through the application. Give the application role no update or delete privileges on runs and use a separate migration owner. Keep duration and status summary columns consistent with the terminal event by deriving both from the same engine result in one insert.

Use graph `schemaVersion` for document decoding, `revision` for optimistic concurrency on any accepted workflow edit including layout, and `engineVersion` for execution rules and interpretation of the trace. V1 documents use integer schema version 1 and engine version string `1`. Snapshot reads render recorded evidence directly. Preserve readers for existing formats when versions advance.

## Run transaction and retry contract

The client generates one UUID for each intentional Run and retains it when retrying that submission. The logical request is the route workflow ID, expected revision, typed input object and optional failed action ID. Compare parsed fields, ignoring JSON object key order. An omitted override maps to SQL NULL. Reject malformed envelopes before entering this protocol.

1. In a PostgreSQL READ COMMITTED transaction, acquire a transaction-scoped advisory lock derived consistently from the run UUID (use its first 64 bits as a signed big-endian integer). On a hash collision distinct IDs just serialize. Look up the full run UUID in a subsequent statement so a waiter sees a committed winner.
2. If a row exists, compare its stored request fields. An exact retry returns the immutable result with HTTP 200, even after the source changes or disappears. A different request returns 409 `RUN_ID_CONFLICT`. Perform this check before loading the workflow or validating node references against a new graph.
3. Otherwise read the workflow by ID with `SELECT ... FOR SHARE`. Missing yields 404. A mismatched revision yields 409 `STALE_REVISION`. Validate and execute the selected document while retaining the row lock. Persist the snapshot and result under the run UUID and return 201 after commit.
4. Save and delete acquire conflicting row locks. If the run wins, its original snapshot survives. If the edit or deletion wins, the run sees the new revision or missing row. Invalid submissions and storage failures roll back with no partial row. A lost response after commit is recovered through step 2. A rejected or rolled-back request has no reserved run ID.

This bounded synchronous transaction trades a short write delay on the source workflow for straightforward consistent capture. The run primary key remains the database uniqueness constraint. Exercise the protocol with separate PostgreSQL connections at the persistence milestone. PostgreSQL documents how a waiting reader sees a committed update and which writes conflict with a shared row lock. [Read Committed isolation](https://www.postgresql.org/docs/current/transaction-iso.html#XACT-READ-COMMITTED) · [Row-level locks](https://www.postgresql.org/docs/current/explicit-locking.html#LOCKING-ROWS)

## Local operation and scope

Use a same-origin application, loopback binding, private PostgreSQL, environment-supplied configuration and synthetic data. Validate host and mutation origin, escape displayed values and omit input and trace contents from routine logs. Apply the limits in [execution semantics](execution-semantics.md) before simulation. Document local retention and startup when Compose ships. Public hosting needs a separate authentication, isolation, retention and operational review.

Keep the top-level frontend and backend modules feature-oriented. Keep fixtures and design records in `docs/`, CI in `.github/workflows/`, and the eventual Compose entry point at the root. Advanced playback, cursor pagination, extra templates, dark mode and advanced keyboard graph editing follow the core experience. Distributed infrastructure and real service integrations have no role in the initial runtime.

## Initial release implementation

The OpenAPI document now includes draft creation without an example, all five example IDs, revision-checked duplication and deletion, and a retained run-summary list. The library filters local summaries in the browser. Spring reads the bundled schema for request validation. JDBC and explicit PostgreSQL transactions implement the storage rules above. Backend compact serialization determines JSON subdocument sizes consistently across save and execution. The total request cap is measured on inbound bytes.

Compose serves the built editor from the same Spring application. The frontend uses component state, a typed fetch client and scoped CSS. The current interactions fit those tools without a global state library or a generated transport layer.

### Draft and run recovery
A create request may carry a structurally valid definition instead of an example ID. This saves a conflicting local edit as an independent revision 1 workflow in one insert. After a stale save the user can keep editing, create this copy, or explicitly discard and reload. The editor retains one unconfirmed run request per workflow in tab session storage until it resolves or the user dismisses recovery. Run inputs are local synthetic data.

## Parallel execution

Format 2 uses a synchronous per-run priority queue in the Java simulation module. The validation module checks structured regions before scheduling. Both versions share action and condition evaluation. The second Flyway migration adds trace format metadata and a database constraint linking graph, engine and trace versions. Existing run rows receive format 1 and retain the original response shape. A run ID reused through another API version conflicts. Lists and workflow mutations are scoped to their API version. See [parallel semantics](parallel-execution.md) and the [v2 OpenAPI contract](openapi-v2.json).

Format 3 extends the existing per-run scheduler with action attempts, backoff and serial synthetic compensation. The third Flyway migration admits matching format 3 snapshots while retaining the version constraints on older history. Analysis still consumes immutable causal events. See [reliability semantics](reliability.md) and the [v3 API](openapi-v3.json).

The fourth migration captures workflow edits and immutable named scenario revisions. The runtime role reads workflow history and appends scenario revisions. A trigger captures workflow history atomically. Scenario runs store the sampler version, original rule set and seed beside their immutable execution evidence. The comparison baseline is an existing run and its candidate is a second immutable run. [Experiments and sampling](scenarios.md)
