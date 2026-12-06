import { Remote } from "./shared";
import { phaseLabel, type Event, type GraphNode, type Run } from "./model";

interface Interval {
  instanceId: string;
  nodeId: string;
  branch: string[];
  startMs: number;
  endMs: number;
  endSequence: number;
  critical: boolean;
  outcome: "completed" | "failed" | "cancelled";
  arrivals: { branch: string; atMs: number; slackMs: number }[];
}
interface Analysis {
  analysisVersion: 1;
  criticalDurationMs: number;
  intervals: Interval[];
}

export function RunTimeline({
  run,
  selected,
  choose,
}: {
  run: Run;
  selected?: string;
  choose: (seq: number) => void;
}) {
  return (
    <Remote<Analysis> path={"/runs/" + run.id + "/analysis"}>
      {(analysis) => (
        <Timeline
          analysis={analysis}
          trace={run.trace}
          nodes={run.workflow.definition.nodes}
          selected={selected}
          choose={choose}
        />
      )}
    </Remote>
  );
}

function Timeline({
  analysis,
  trace,
  nodes,
  selected,
  choose,
}: {
  analysis: Analysis;
  trace: Event[];
  nodes: GraphNode[];
  selected?: string;
  choose: (seq: number) => void;
}) {
  const labels = new Map(nodes.map((n) => [n.id, n.label]));
  function intervalLabel(i: Interval) {
    const event = trace[i.endSequence];
    return [
      labels.get(i.nodeId) ?? i.nodeId,
      phaseLabel(event),
      event?.error?.code === "ATTEMPT_TIMEOUT" ? "Timed out" : "",
    ]
      .filter(Boolean)
      .join(" · ");
  }
  const lanes = new Map<string, Interval[]>();
  for (const interval of analysis.intervals) {
    const lane = interval.branch.join(" / ") || "Main";
    if (!lanes.has(lane)) lanes.set(lane, []);
    lanes.get(lane)!.push(interval);
  }
  const duration = analysis.criticalDurationMs;
  const active = analysis.intervals.find((i) => i.instanceId === selected);
  return (
    <section className="analysis-body" aria-label="Critical path analysis">
      <h3>Critical path · {duration} ms</h3>
      {active && active.arrivals.length > 0 && (
        <div className="join-detail">
          <strong>
            {labels.get(active.nodeId)} released at {active.startMs} ms
          </strong>
          <ul>
            {active.arrivals.map((a) => (
              <li key={a.branch}>
                {a.branch} arrived at {a.atMs} ms · {a.slackMs} ms slack
                {a.slackMs === 0 ? " · determined release" : ""}
              </li>
            ))}
          </ul>
        </div>
      )}
      {duration > 0 && (
        <figure className="lane-chart">
          <figcaption>Timed work by branch</figcaption>
          <div className="lane-row">
            <span>Virtual time</span>
            <div className="time-axis">
              <span>0 ms</span>
              <span>{duration} ms</span>
            </div>
          </div>
          {[...lanes].map(([lane, rows]) => {
            const timed = rows.filter((i) => i.endMs > i.startMs);
            if (!timed.length) return null;
            return (
              <div className="lane-row" key={lane}>
                <span>{lane}</span>
                <div className="lane-track">
                  {timed.map((i) => {
                    const label = intervalLabel(i);
                    const text =
                      label +
                      " · " +
                      i.startMs +
                      "–" +
                      i.endMs +
                      " ms · " +
                      i.outcome +
                      (i.critical ? " · Critical" : "");
                    return (
                      <button
                        key={i.instanceId}
                        title={text}
                        aria-label={text}
                        aria-pressed={selected === i.instanceId}
                        className={i.critical ? "critical-bar" : "elapsed-bar"}
                        style={{
                          left: (100 * i.startMs) / duration + "%",
                          width: (100 * (i.endMs - i.startMs)) / duration + "%",
                        }}
                        onClick={() => choose(i.endSequence)}
                      >
                        {label}
                      </button>
                    );
                  })}
                </div>
              </div>
            );
          })}
        </figure>
      )}
      <table className="intervals">
        <caption>Executed instances by branch</caption>
        <thead>
          <tr>
            <th scope="col">Instance</th>
            <th scope="col">Elapsed</th>
            <th scope="col">Start–finish</th>
            <th scope="col">Outcome</th>
          </tr>
        </thead>
        {[...lanes].map(([lane, rows]) => (
          <tbody key={lane}>
            <tr>
              <th colSpan={4} scope="rowgroup">
                {lane}
              </th>
            </tr>
            {rows.map((i) => {
              const label = intervalLabel(i);
              return (
                <tr
                  key={i.instanceId}
                  className={
                    selected === i.instanceId ? "selected-interval" : undefined
                  }
                >
                  <th scope="row">
                    <button onClick={() => choose(i.endSequence)}>
                      {label}
                    </button>
                  </th>
                  <td>{i.endMs - i.startMs} ms</td>
                  <td>
                    {i.startMs}–{i.endMs} ms
                  </td>
                  <td>
                    {i.outcome}
                    {i.critical ? " · Critical" : ""}
                  </td>
                </tr>
              );
            })}
          </tbody>
        ))}
      </table>
    </section>
  );
}
