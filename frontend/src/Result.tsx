import { useEffect, useState } from "react";
import {
  ArrowUpRight,
  ChevronLeft,
  ChevronRight,
  Pause,
  Play,
} from "lucide-react";
import { ExperimentActions, ScenarioEvidence } from "./Experiments";
import { RunTimeline } from "./RunTimeline";
import { Canvas } from "./Canvas";
import { api, ApiError, studioLink } from "./api";
import { Crumb, KindIcon, StatusLabel } from "./shared";
import { phaseLabel, time, type Run, type Workflow } from "./model";
export function Result({ run }: { run: Run }) {
  const { workflow, trace } = run;
  const finish = trace[trace.length - 1];
  const failure = trace.find(
    (e) =>
      e.type === "node_failed" &&
      (finish?.failureInstanceId
        ? e.instanceId === finish.failureInstanceId
        : !e.willRetry),
  );
  const [analysisOpen, setAnalysisOpen] = useState(false);
  const [current, setCurrent] = useState(trace.length - 1),
    [playing, play] = useState(false);
  const [selected, select] = useState<string | null>(
    () => failure?.nodeId ?? trace.find((e) => e.decision)?.nodeId ?? null,
  );
  const [source, setSource] = useState<"available" | "deleted" | "unknown">(
    "unknown",
  );
  useEffect(() => {
    api<Workflow>("/workflows/" + workflow.id)
      .then(() => setSource("available"))
      .catch((e) => {
        if (e instanceof ApiError && e.status === 404) setSource("deleted");
      });
  }, [workflow.id]);
  useEffect(() => {
    if (!playing) return;
    if (current >= trace.length - 1) {
      play(false);
      return;
    }
    const timer = setTimeout(() => step(current + 1), 550);
    return () => clearTimeout(timer);
  }, [current, playing, trace.length]);
  function step(index: number) {
    setCurrent(index);
    const event = trace[index];
    if (event?.nodeId) select(event.nodeId);
  }
  const visible = trace.slice(0, current + 1),
    node = workflow.definition.nodes.find((n) => n.id === selected);
  const latest = visible.slice().reverse();
  const entered = latest.find(
    (e) => e.nodeId === selected && e.type === "node_entered",
  );
  const result = latest.find(
    (e) =>
      e.nodeId === selected &&
      e.instanceId === entered?.instanceId &&
      (e.type === "node_completed" ||
        e.type === "node_failed" ||
        e.type === "node_cancelled"),
  );
  const decision = result?.decision ?? result?.condition;
  const outcome =
    failure ??
    trace
      .slice()
      .reverse()
      .find((e) => e.type === "node_failed" || e.type === "node_completed");
  const end = workflow.definition.nodes.find((n) => n.id === outcome?.nodeId);
  const event = trace[current]!;
  return (
    <main className="studio">
      <div className="studio-bar">
        <div>
          <Crumb history title="Run snapshot" />
          <h1>{workflow.name}</h1>
        </div>
        <div className="spacer" />
        <StatusLabel status={run.status} />
        <span className="mono">{run.virtualDurationMs} ms</span>
        {source === "available" ? (
          <a className="button" href={studioLink("/workflows/" + workflow.id)}>
            Open current workflow <ArrowUpRight />
          </a>
        ) : source === "deleted" ? (
          <span className="hint">Source deleted</span>
        ) : null}
      </div>
      <div className="result-layout">
        <div className="result-left">
          <Canvas
            graph={workflow.definition}
            events={visible}
            selected={selected}
            select={(id) => {
              select(id);
              if (analysisOpen && id) {
                const finished = trace
                  .slice()
                  .reverse()
                  .find((e) => e.nodeId === id && e.durationMs !== undefined);
                if (finished) {
                  play(false);
                  step(finished.seq);
                }
              }
            }}
          />
          <section className="timeline">
            <div className="panel-title">
              <h2>{analysisOpen ? "Execution timeline" : "Execution trace"}</h2>
              {(run.traceFormatVersion ?? 1) >= 2 && (
                <button
                  aria-pressed={analysisOpen}
                  onClick={() => {
                    play(false);
                    setAnalysisOpen(!analysisOpen);
                  }}
                >
                  {analysisOpen ? "Show events" : "Analyze critical path"}
                </button>
              )}
              <div className="spacer" />
              <span className="mono">
                Event {current + 1} / {trace.length} · {event.atMs} ms
              </span>
              <button
                className="icon-btn"
                aria-label="Previous event"
                disabled={current === 0}
                onClick={() => {
                  play(false);
                  step(current - 1);
                }}
              >
                <ChevronLeft />
              </button>
              <button
                className="icon-btn"
                aria-label={playing ? "Pause replay" : "Play trace"}
                onClick={() => {
                  if (current === trace.length - 1) step(0);
                  play(!playing);
                }}
              >
                {playing ? <Pause /> : <Play />}
              </button>
              <button
                className="icon-btn"
                aria-label="Next event"
                disabled={current === trace.length - 1}
                onClick={() => {
                  play(false);
                  step(current + 1);
                }}
              >
                <ChevronRight />
              </button>
            </div>
            {analysisOpen ? (
              <RunTimeline
                run={run}
                selected={entered?.instanceId}
                choose={(seq) => {
                  play(false);
                  step(seq);
                }}
              />
            ) : (
              <div className="events">
                {trace.map((e) => (
                  <button
                    key={e.seq}
                    className={"event " + (e.seq === current ? "current" : "")}
                    onClick={() => {
                      play(false);
                      step(e.seq);
                    }}
                  >
                    <span className="mono">
                      {String(e.seq + 1).padStart(2, "0")}
                    </span>
                    <span className="event-type">
                      {phaseLabel(e)} {e.type.replaceAll("_", " ")}
                    </span>
                    <strong>
                      {workflow.definition.nodes.find((n) => n.id === e.nodeId)
                        ?.label ?? "Simulation"}
                    </strong>
                    <span className="mono">{e.atMs} ms</span>
                  </button>
                ))}
              </div>
            )}
          </section>
        </div>
        <aside className="inspector result-inspector">
          <div className="panel-title">
            <h2>Run inspector</h2>
          </div>
          <div className="panel-body">
            <div className="eyebrow">Terminal outcome</div>
            <h2>{end?.label}</h2>
            <p className="hint">
              Revision {workflow.revision} · Engine {run.engineVersion}
              <br />
              {time(run.createdAt)}
            </p>
            {run.traceFormatVersion === 3 && <ExperimentActions run={run} />}
            {finish?.failureInstanceId && (
              <section className="subsection">
                <h3>Recovery summary</h3>
                <p>
                  Original failure · {end?.label} · {failure?.error?.code}
                </p>
                <p>Compensation outcome · {finish.compensationOutcome}</p>
                {trace
                  .filter(
                    (e) =>
                      e.phase === "compensation" && e.durationMs !== undefined,
                  )
                  .map((e) => (
                    <button
                      key={e.seq}
                      onClick={() => {
                        play(false);
                        step(e.seq);
                      }}
                    >
                      {
                        workflow.definition.nodes.find((n) => n.id === e.nodeId)
                          ?.label
                      }{" "}
                      · {e.type === "node_failed" ? "failed" : "succeeded"}
                    </button>
                  ))}
              </section>
            )}
            {node && (
              <section className="subsection">
                <div className="inspector-heading">
                  <KindIcon kind={node.type} />
                  <strong>{node.label}</strong>
                </div>
                {entered?.instanceId && (
                  <dl>
                    {phaseLabel(entered) && (
                      <>
                        <dt>Phase</dt>
                        <dd>{phaseLabel(entered)}</dd>
                      </>
                    )}
                    <dt>Execution instance</dt>
                    <dd>{entered.instanceId}</dd>
                    <dt>Branch</dt>
                    <dd>{entered.branch?.join(" / ") || "Main"}</dd>
                    {entered.predecessors?.length ? (
                      <>
                        <dt>Predecessors</dt>
                        <dd>{entered.predecessors.join(", ")}</dd>
                      </>
                    ) : null}
                  </dl>
                )}
                {entered && <ScenarioEvidence entry={entered} />}
                {result ? (
                  <>
                    {result.type === "node_cancelled" && (
                      <p>
                        {result.reason ?? "Cancelled after a sibling failed."}
                      </p>
                    )}
                    <div className="metrics">
                      <span>
                        Virtual duration<strong>{result.durationMs} ms</strong>
                      </span>
                      <span>
                        Finished at<strong>{result.atMs} ms</strong>
                      </span>
                    </div>
                    {result.phase === "attempt" && result.error && (
                      <p>
                        {result.willRetry
                          ? "Retry scheduled after backoff."
                          : result.error.code === "FORCED_ACTION_FAILURE"
                            ? "Forced failure ended forward execution."
                            : "Attempt budget exhausted (" +
                              result.attempt +
                              " of " +
                              (node.config.policy?.maxAttempts ?? 1) +
                              ")."}
                      </p>
                    )}
                    {decision && (
                      <>
                        <h3>Decision evidence</h3>
                        <dl>
                          <dt>Source</dt>
                          <dd>
                            {decision.source.kind === "input"
                              ? "Run input"
                              : workflow.definition.nodes.find(
                                  (n) =>
                                    decision.source.kind === "action" &&
                                    n.id === decision.source.nodeId,
                                )?.label}
                          </dd>
                          <dt>Field</dt>
                          <dd>{decision.field}</dd>
                          <dt>Observed</dt>
                          <dd>
                            {JSON.stringify(decision.observed) ?? "Unavailable"}
                          </dd>
                          <dt>Comparison</dt>
                          <dd>
                            {decision.operator}{" "}
                            {JSON.stringify(decision.literal)}
                          </dd>
                          {decision.result !== undefined && (
                            <>
                              <dt>Selected branch</dt>
                              <dd>{String(decision.result)}</dd>
                            </>
                          )}
                        </dl>
                      </>
                    )}
                    {result.output && (
                      <>
                        <h3>Action output</h3>
                        <pre>{JSON.stringify(result.output, null, 2)}</pre>
                      </>
                    )}
                    {result.error && (
                      <p className="failure">
                        <strong>{result.error.code}</strong>
                        <br />
                        {result.error.message}
                      </p>
                    )}
                  </>
                ) : (
                  <p className="hint">
                    {visible.some(
                      (e) => e.type === "node_entered" && e.nodeId === node.id,
                    )
                      ? "Execution entered this node."
                      : "This node has not executed at the selected event."}
                  </p>
                )}
              </section>
            )}
            <section className="subsection">
              <h3>Recorded input</h3>
              <pre>{JSON.stringify(run.input, null, 2)}</pre>
              {run.failActionId && (
                <p>
                  Failure override ·{" "}
                  {
                    workflow.definition.nodes.find(
                      (n) => n.id === run.failActionId,
                    )?.label
                  }{" "}
                  (
                  {trace.some((e) => e.error?.code === "FORCED_ACTION_FAILURE")
                    ? "applied"
                    : "unused"}
                  )
                </p>
              )}
            </section>
          </div>
        </aside>
      </div>
    </main>
  );
}
