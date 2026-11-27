# Graph format 1 and engine version 1

The [OpenAPI document](openapi.json) defines field names. The [payment fixtures](fixtures/payment/) give concrete requests and traces. Indices in traces are zero-based.

## A draft and an executable graph

A definition contains its schema version, ordered node and edge arrays, and no editor session state. Each node has a stable graph-local ID, type, label, finite canvas coordinates and a configuration object. Each edge has a unique edge ID, source node, source port and target node. The edge ID is preserved in the execution evidence. Multiple incoming edges can converge on one node. Only one path is active. Reordering the graph arrays has no effect on execution.

| Checkpoint | Enforced rules | Result |
| --- | --- | --- |
| Decode and save | Require a supported version and well-formed envelope. Validate supplied scalar types, integer ranges, configuration keys for the selected node type, and source port names. Enforce unique node IDs, unique edge IDs, and both endpoint references. Accept absent configuration fields on drafts. | Reject unsafe structure with located issues. A structural rejection makes no edit. Save structurally valid drafts even if incomplete or cyclic, increment revision and return current run-readiness issues. |
| Before a run | Require exactly one Start, one or more End nodes, no incoming edge on Start, no cycle anywhere, and reachability of every node from Start. Each declared output port must have exactly one edge. End has none. Require all configuration listed below. A condition referencing an action must identify an existing Action. Validate the submitted input and override. | Return 422 for invalid semantics and leave history untouched. An editor may prevent connections that would make a draft unrunnable. The server still checks the whole graph. |
| During execution | Read fields only when the selected path reaches a condition. An action's output becomes available upon successful completion. | A missing field, an unavailable action result, an incompatible observed type or an action failure stops the run and records evidence. |

Return validation issues in stable order by field path (JSON Pointer with array indices), then code. Include node or edge ID where known. Use one issue per violation. Size limits apply before expensive traversal. Initial limits are 100 nodes, 200 edges, 256 KiB per definition, 16 KiB each for run input and individual action output, and a 512 KiB cap on inbound request bodies. For JSON subdocument sizes, measure compact UTF-8 JSON of the decoded value as serialized by the backend, excluding insignificant whitespace. Reject duplicate object keys during decoding. Require Unicode scalar values in strings and reject the null character in keys and values so every accepted document can round-trip through PostgreSQL JSONB. Structural types and bounds also apply on direct API calls.

## Values and node rules

Input and successful output are immutable flat maps. Values may be strings, Booleans or safe integers from −9007199254740991 through 9007199254740991. Field names are literal keys, including when they contain a dot. Numeric literals must denote integral safe values. Compare strings exactly, with case preserved, and never convert between value types. Coordinates are finite numbers. Durations are integer milliseconds between 0 and 86400000 inclusive.

| Type | Required configuration for execution | Behavior |
| --- | --- | --- |
| `start` | Empty object | Enter at virtual time zero and complete immediately through `next`. |
| `action` | `durationMs` and `outcome` (succeeded or failed). Optional fixed `output` defaults to an empty object. A configured failed action requires a nonblank `failureMessage`. | Advance the full duration, even on failure. On success publish the fixed output under this node ID, then follow `next`. A configured failure yields `ACTION_FAILED`. A matching override takes precedence and yields `FORCED_ACTION_FAILURE` with message “Action failure forced for this run.” Neither failure publishes output or takes an edge. |
| `condition` | `source` identifying input or an Action by ID, `field`, `operator` and scalar `literal` | At zero cost, read the field and compare it. Use `eq` or `ne` on like types. Use `lt`, `lte`, `gt`, `gte` with integer literals and integer observations. Record the observation and Boolean result, then take the corresponding `true` or `false` port. |
| `delay` | `durationMs` | Advance the clock by that duration and follow `next`. |
| `end` | Empty object | Complete at zero cost with no selected edge and finish the run successfully. The node label identifies the business result. |

A typed comparison with an incompatible observation fails with `TYPE_MISMATCH`, including for inequality. If the action source has not executed, use `OUTPUT_UNAVAILABLE`. If the source exists but the field is absent, use `FIELD_MISSING`. Include the condition source, field, operator, literal and available observation with the failure. An override must name an Action in the recorded revision. If that action is on an untaken path, retain the request and report it as unused in the inspector by checking the trace for its forced failure.

## Trace rules

Start the virtual clock at zero. Use an integer accumulator with at least 64 bits. Emit events in the following order.

1. Emit `run_started` at zero.
2. Before executing a node, emit `node_entered`. On success, emit `node_completed` with its duration and selected edge ID if it has a successor. Include output for an Action and decision evidence for a Condition. For End, its ID resolves the label in the immutable snapshot.
3. On failure, emit `node_failed` with elapsed node duration, error code and message. Follow it immediately with `run_finished` carrying status `failed`. A completed End is followed by `run_finished` carrying status `succeeded`.
4. Start sequence numbering at 0 and increment by one per event. Every event carries its virtual `atMs`. Only a timed node may advance time. The run's `virtualDurationMs` equals the final event time. Use the sequence to order events with equal timestamps.

Guard execution at 100 node visits as a backstop. A violated internal invariant aborts and rolls back the request as a server error. With successful graph validation the visit limit cannot be exceeded. Do not store wall time, request IDs, random values or host-dependent values in semantic events. A repeated semantic request under the same engine version produces the same trace. Intentional repeated runs use fresh run IDs. HTTP retries reuse the original ID.

## Payment reference cases

`workflow.json` is the saved revision 1 snapshot. Each scenario file names an expected trace and carries the exact run request. For the decline fixture only, apply the documented single property edit to a copy of revision 1 and save it as revision 2. The action output drives the branch. The input is synthetic context recorded with the run.

| Scenario | Source and override | Expected evidence |
| --- | --- | --- |
| Approval | Revision 1, fixed output `approved=true` | Start → Authorize payment → Authorization approved? → Payment approved. Decision observes true and selects `approve`. Success at 120 ms. |
| Decline | Revision 2, fixed output `approved=false` | Same first three nodes. Decision observes false and selects `decline` to Payment declined. Success at 120 ms. |
| Forced failure | Revision 1, force `authorize` | Start → Authorize payment. Failure at 120 ms. No published output, decision or End visit. |

The revision 1 forced-failure case is an independent scenario against that saved revision. To demonstrate all three as fresh runs in one installation, run approval and failure before saving revision 2. Once revision 2 exists, a fresh revision 1 submission is stale. Retrying a previously recorded revision 1 request still returns its original snapshot.

Both editor and API compare decoded field names. Numeric acceptance uses the exact decimal value before conversion to a browser number. Integral spellings such as 1.20e1 represent 12. Fractional values that would round to an integer are rejected.
