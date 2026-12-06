# Incremental delivery and review gates

| Milestone | Deliverable | Acceptance and verification |
| --- | --- | --- |
| 1. Freeze the payment contract | Architecture, graph and engine semantics, core OpenAPI document, one payment graph and three manually specified expected traces. | Run `node --test tests/contracts.test.mjs`. Review the selected edges, observed values, duration and terminal status against the three hand-calculated paths. Inspect staged changes and run `git diff --cached --check`. Commit and stop for review. |
| 2. Deliver the first usable editor and result | Create the payment example, open it in React Flow, edit the authorization outcome, save, run and inspect it. Persist the workflow and an immutable run snapshot through the Java engine, PostgreSQL and one initial Flyway migration. Start through Compose. | Execute all three golden cases against the engine. Use real PostgreSQL connections to exercise simultaneous identical and conflicting submissions, stale submissions, rollback, and retries after edit and deletion. Reload an earlier result after edit, deletion and restart. Use a browser test to change the output, save, run and select the condition to inspect its evidence. |
| 3. Complete authoring | Add placement and connections for all five node types, properties editing, saveable incomplete drafts, located issues and a small workflow library with rename, duplicate and delete. | Build a branching graph from a blank workflow, reload it and fix an invalid connection. Test conflicting edits in two tabs and library empty, loading and request-error states. |
| 4. Extend history and debugging | Browse historical runs and inspect their snapshots across workflows. Refine run configuration and executed-path inspection. | Verify current and historical canvases diverge correctly after a graph change and that a deleted source leaves its retained runs discoverable. |
| 5. Qualify V0.1 | Expand examples, themes, accessibility and playback in response to review of the working core. Add CI checks and finish local startup and retention guidance. | Qualify the approved V0.1 journeys through the normal UI. Decide on cursor pagination when measured listing needs justify it. |

The owner approved delivery of milestones 2–5 as a sequence of locally verified commits. See the README for the implemented release and verification commands.

## Reliability release

| Milestone | Review evidence |
| --- | --- |
| 6. Correctness and recovery | Exact JSON fields survive replay. Invalid input sends no save or run. Stale drafts can be copied, interrupted runs recovered and historical data restored. |
| 7. Deterministic parallel execution | Named fork branches and paired joins can be authored, saved and inspected. Fulfillment releases at 140 ms and succeeds at 150 ms. Test equal-time ordering, cancelled work, version isolation and retained v1 snapshots. |
| 8. Critical-path analysis | Derive intervals, tied critical branches and join slack from causal evidence. Qualify a timeline and accessible table against revisions and deleted sources. |
| 9. Failure recovery | Inspect separate attempts, virtual backoff and deadlines. Verify reverse-order synthetic compensation, preservation of the forward failure and immutable format 1–3 history. |
| 10. Reproducible scenarios | Retain immutable scenario and workflow revisions, verify independent keyed draws and recover a selected run after restart. Compare distinct captured revisions under an identical experiment and identify unpaired actions. |
