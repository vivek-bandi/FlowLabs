import { useState } from "react";
import { api, studioLink } from "./api";
import { Remote } from "./shared";
import { message, type Event, type Run } from "./model";

export function ExperimentActions({ run }: { run: Run }) {
  const [revision, choose] = useState(""),
    [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  async function execute(compare: boolean) {
    const key =
      "flowlab:experiment:" + run.id + ":" + (compare ? revision : "reproduce");
    setBusy(true);
    setError("");
    try {
      const runId = sessionStorage.getItem(key) ?? crypto.randomUUID();
      sessionStorage.setItem(key, runId);
      const result = await api<Run>(
        "/runs/" + run.id + (compare ? "/compare" : "/reproduce"),
        "POST",
        { runId, ...(compare ? { candidateRevision: Number(revision) } : {}) },
      );
      sessionStorage.removeItem(key);
      location.assign(
        compare
          ? studioLink("/runs/" + run.id) + "&compare=" + result.id
          : studioLink("/runs/" + result.id),
      );
    } catch (e) {
      setError(message(e));
      setBusy(false);
    }
  }
  return (
    <section className="subsection">
      <h3>Reproduce or compare</h3>
      {run.experiment && (
        <p>
          {run.experiment.name} · r{run.experiment.revision}
          <br />
          Seed <code>{run.experiment.seed}</code>
        </p>
      )}
      <button disabled={busy} onClick={() => execute(false)}>
        Reproduce this run
      </button>
      <Remote<number[]> path={"/workflows/" + run.workflow.id + "/revisions"}>
        {(revisions) =>
          revisions.some((r) => r !== run.workflow.revision) ? (
            <>
              <label>
                Compare with revision
                <select
                  value={revision}
                  onChange={(e) => choose(e.target.value)}
                >
                  <option value="">Choose revision</option>
                  {revisions
                    .filter((r) => r !== run.workflow.revision)
                    .map((r) => (
                      <option key={r} value={r}>
                        r{r}
                      </option>
                    ))}
                </select>
              </label>
              <button
                disabled={busy || !revision}
                onClick={() => execute(true)}
              >
                Run comparison
              </button>
            </>
          ) : (
            <p className="hint">
              A second captured revision is needed for comparison.
            </p>
          )
        }
      </Remote>
      {error && <p role="alert">{error}</p>}
    </section>
  );
}

function cause(run: Run) {
  const terminal = run.trace[run.trace.length - 1];
  const failed = run.trace.find(
    (e) =>
      e.type === "node_failed" && e.instanceId === terminal?.failureInstanceId,
  );
  if (failed) return failed.nodeId + " · " + failed.error?.code;
  return (
    run.trace.filter((e) => e.type === "node_completed").at(-1)?.nodeId ??
    run.status
  );
}
function path(run: Run) {
  return run.trace
    .filter((e) => e.edgeId || e.edgeIds?.length)
    .flatMap((e) => e.edgeIds ?? [e.edgeId!]);
}
function pathLabels(run: Run) {
  const nodes = new Map(
    run.workflow.definition.nodes.map((n) => [n.id, n.label]),
  );
  const edges = new Map(run.workflow.definition.edges.map((e) => [e.id, e]));
  return path(run)
    .map((id) => {
      const e = edges.get(id);
      return e
        ? (nodes.get(e.source) ?? e.source) +
            " [" +
            e.sourcePort +
            "] → " +
            (nodes.get(e.target) ?? e.target)
        : id;
    })
    .join(" · ");
}
function observations(run: Run, id: string) {
  return (
    run.trace
      .filter(
        (e) =>
          e.phase === "attempt" && e.nodeId === id && e.type === "node_entered",
      )
      .map((e) => {
        const applied = e.injection;
        return [
          "Attempt " + e.attempt,
          applied?.durationMs !== undefined ? applied.durationMs + " ms" : "",
          applied?.failureDraw !== undefined
            ? "draw " + applied.failureDraw
            : "",
          applied?.outcome,
        ]
          .filter(Boolean)
          .join(" · ");
      })
      .join("; ") || "Unreached"
  );
}
function attemptCount(run: Run, id?: string) {
  return run.trace.filter(
    (e) =>
      e.type === "node_entered" &&
      e.phase === "attempt" &&
      (!id || e.nodeId === id),
  ).length;
}
export function Comparison({
  baseline,
  candidate,
}: {
  baseline: Run;
  candidate: Run;
}) {
  const a = baseline,
    b = candidate,
    x = a.experiment,
    y = b.experiment;
  const paired =
    a.workflow.id === b.workflow.id &&
    a.workflow.revision !== b.workflow.revision &&
    a.engineVersion === b.engineVersion &&
    x?.scenarioId === y?.scenarioId &&
    x?.revision === y?.revision &&
    x?.seed === y?.seed &&
    a.failActionId === b.failActionId &&
    Object.keys(a.input).length === Object.keys(b.input).length &&
    Object.keys(a.input).every((k) => a.input[k] === b.input[k]);
  if (!paired)
    return (
      <p role="alert">
        These runs do not share the same workflow, inputs and experiment across
        distinct revisions.
      </p>
    );
  const actions = (run: Run) =>
    new Map(
      run.workflow.definition.nodes
        .filter((n) => n.type === "action")
        .map((n) => [n.id, n.label]),
    );
  const left = actions(a),
    right = actions(b);
  const delta = b.virtualDurationMs - a.virtualDurationMs;
  return (
    <main className="listing">
      <h1>Revision comparison</h1>
      <p>
        {a.workflow.name} · r{a.workflow.revision} → r{b.workflow.revision}
      </p>
      {x && (
        <p>
          {x.name} · scenario r{x.revision} · seed <code>{x.seed}</code>
        </p>
      )}
      <p>
        <strong>
          Duration change · {delta > 0 ? "+" : ""}
          {delta} ms
        </strong>
      </p>
      <table>
        <thead>
          <tr>
            <th>Observation</th>
            {[a, b].map((run) => (
              <th key={run.id}>
                <a href={studioLink("/runs/" + run.id)}>
                  Open revision {run.workflow.revision} run
                </a>
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {[
            [
              "Virtual duration",
              a.virtualDurationMs + " ms",
              b.virtualDurationMs + " ms",
            ],
            ["Terminal status", a.status, b.status],
            ["Terminal cause", cause(a), cause(b)],
            ["Action attempts", attemptCount(a), attemptCount(b)],
            [
              JSON.stringify(path(a)) === JSON.stringify(path(b))
                ? "Executed edges · same"
                : "Executed edges · changed",
              pathLabels(a),
              pathLabels(b),
            ],
          ].map(([label, v, w]) => (
            <tr key={label}>
              <th scope="row">{label}</th>
              <td>{v}</td>
              <td>{w}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <h2>Action pairing</h2>
      <table>
        <thead>
          <tr>
            <th>Action</th>
            <th>Pairing</th>
            <th>Baseline attempts</th>
            <th>Candidate attempts</th>
          </tr>
        </thead>
        <tbody>
          {[...new Set([...left.keys(), ...right.keys()])].map((id) => (
            <tr key={id}>
              <th scope="row">
                {right.get(id) ?? left.get(id)} <small>{id}</small>
              </th>
              <td>
                {!left.has(id)
                  ? "Added · unpaired"
                  : !right.has(id)
                    ? "Removed · unpaired"
                    : "Paired"}
              </td>
              <td>{left.has(id) ? observations(a, id) : "—"}</td>
              <td>{right.has(id) ? observations(b, id) : "—"}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </main>
  );
}

export function ScenarioEvidence({ entry }: { entry: Event }) {
  const evidence = entry.injection;
  if (!evidence) return null;
  const rule = evidence.rule;
  return (
    <section>
      <h3>Scenario evidence</h3>
      <dl>
        <dt>Target</dt>
        <dd>
          {rule.actionId} · attempt {rule.attempt}
        </dd>
        {evidence.durationMs !== undefined && (
          <>
            <dt>
              {rule.durationMs !== undefined
                ? "Fixed duration"
                : "Sampled duration"}
            </dt>
            <dd>
              {evidence.durationMs} ms
              {rule.durationMs === undefined
                ? " (range " +
                  rule.minDurationMs +
                  "–" +
                  rule.maxDurationMs +
                  " ms)"
                : ""}
            </dd>
          </>
        )}
        {evidence.failureDraw !== undefined && (
          <>
            <dt>Failure draw</dt>
            <dd>
              {evidence.failureDraw} against {rule.failureBps} basis points
            </dd>
          </>
        )}
        {(rule.outcome || evidence.failureDraw !== undefined) && (
          <>
            <dt>Scenario outcome</dt>
            <dd>{evidence.outcome ?? "Use configured outcome"}</dd>
          </>
        )}
      </dl>
    </section>
  );
}
