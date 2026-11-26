import { useEffect, useRef, useState } from "react";
import {
  AlertCircle,
  Check,
  GripVertical,
  PanelLeftClose,
  PanelLeftOpen,
  Play,
  Save,
  Settings2,
  SlidersHorizontal,
  Trash2,
} from "lucide-react";
import { api, ApiError } from "./api";
import { Canvas } from "./Canvas";
import { Inspector } from "./Inspector";
import { Crumb, KindIcon } from "./shared";
import {
  connectionIssue,
  kinds,
  labels,
  message,
  newNode,
  parseFields,
  type Graph,
  type GraphNode,
  type Kind,
  type Report,
  type Workflow,
  type Run,
} from "./model";

const help: Record<Kind, string> = {
  start: "Entry point",
  action: "Simulated work",
  condition: "Branch by value",
  delay: "Advance time",
  end: "Finish a path",
};
export function Editor({ initial }: { initial: Workflow }) {
  const [saved, setSaved] = useState(initial),
    [graph, setGraph] = useState(initial.definition),
    [name, setName] = useState(initial.name);
  const [selected, setSelected] = useState<string | null>(null),
    [mode, setMode] = useState<"node" | "run">("node"),
    [compact, collapse] = useState(false);
  const [busy, setBusy] = useState(false),
    [error, setError] = useState(""),
    [fieldError, setFieldError] = useState(""),
    [report, setReport] = useState<Report | null>(initial.validation);
  const [input, setInput] = useState("{}"),
    [fail, setFail] = useState(""),
    [inspected, setInspected] = useState(false);
  const pending = useRef<{ signature: string; id: string } | null>(null),
    leaving = useRef(false),
    inFlight = useRef(false);
  const dirty = graph !== saved.definition || name !== saved.name;
  const node = graph.nodes.find((n) => n.id === selected),
    edge = graph.edges.find((e) => e.id === selected);
  function change(next: Graph) {
    setGraph(next);
    setReport(null);
    setError("");
  }
  function select(id: string | null) {
    if (fieldError && id !== selected) {
      setError("Fix the invalid output before changing selection.");
      return;
    }
    setSelected(id);
    setMode("node");
  }
  function add(kind: Kind, position?: GraphNode["position"]) {
    if (fieldError) return;
    const n = newNode(
      kind,
      position ?? {
        x: 80 + (graph.nodes.length % 3) * 215,
        y: 80 + Math.floor(graph.nodes.length / 3) * 125,
      },
    );
    change({ ...graph, nodes: [...graph.nodes, n] });
    select(n.id);
  }
  function connect(source: string, port: string, target: string) {
    const issue = connectionIssue(graph, source, port, target);
    if (issue) {
      setError(issue);
      return;
    }
    change({
      ...graph,
      edges: [
        ...graph.edges,
        { id: crypto.randomUUID(), source, sourcePort: port, target },
      ],
    });
  }
  function remove(ids: string[], links: string[]) {
    change({
      ...graph,
      nodes: graph.nodes.filter((n) => !ids.includes(n.id)),
      edges: graph.edges.filter(
        (e) =>
          !links.includes(e.id) &&
          !ids.includes(e.source) &&
          !ids.includes(e.target),
      ),
    });
    if (ids.includes(fail)) setFail("");
    setFieldError("");
    setSelected(null);
  }
  async function persist(): Promise<Workflow> {
    if (fieldError) throw Error(fieldError);
    if (!dirty) return saved;
    const result = await api<Workflow>("/workflows/" + saved.id, "PUT", {
      name,
      definition: graph,
      expectedRevision: saved.revision,
    });
    setSaved(result);
    setGraph(result.definition);
    setName(result.name);
    setReport(result.validation);
    return result;
  }
  async function perform(action: "save" | "validate" | "run") {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setError("");
    try {
      if (action === "validate") {
        setReport(await api<Report>("/validation", "POST", graph));
        setInspected(true);
        return;
      }
      const fields = action === "run" ? parseFields(input) : {};
      const current = await persist();
      if (action === "save") {
        setInspected(true);
        return;
      }
      if (!current.validation.runnable) {
        setReport(current.validation);
        setInspected(true);
        return;
      }
      const data = {
        expectedRevision: current.revision,
        input: fields,
        ...(fail ? { failActionId: fail } : {}),
      };
      const signature = JSON.stringify(data);
      if (pending.current?.signature !== signature)
        pending.current = { id: crypto.randomUUID(), signature };
      const run = await api<Run>("/workflows/" + current.id + "/runs", "POST", {
        ...data,
        runId: pending.current.id,
      });
      leaving.current = true;
      location.assign("/runs/" + run.id);
    } catch (e) {
      setError(message(e));
      if (e instanceof ApiError && e.issues.length) {
        setReport({ runnable: false, issues: e.issues });
        setInspected(true);
      }
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }
  useEffect(() => {
    function unload(e: BeforeUnloadEvent) {
      if ((dirty || fieldError) && !leaving.current) {
        e.preventDefault();
        e.returnValue = "";
      }
    }
    function key(e: KeyboardEvent) {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "s") {
        e.preventDefault();
        void perform("save");
      }
    }
    window.addEventListener("beforeunload", unload);
    window.addEventListener("keydown", key);
    return () => {
      window.removeEventListener("beforeunload", unload);
      window.removeEventListener("keydown", key);
    };
  });
  return (
    <main className="studio">
      <div className="studio-bar">
        <div>
          <Crumb title="Editor" />
          <input
            className="workflow-name"
            aria-label="Workflow name"
            value={name}
            disabled={busy}
            onChange={(e) => setName(e.target.value)}
          />
        </div>
        <div className="spacer" />
        <span className="save-state">
          {dirty ? "Unsaved changes" : "Saved"} · r{saved.revision}
        </span>
        <button
          disabled={busy || !!fieldError || !name.trim()}
          onClick={() => perform("save")}
        >
          <Save />
          Save
        </button>
        <button
          className="primary"
          disabled={busy || !!fieldError || !name.trim()}
          onClick={() => perform("run")}
        >
          <Play />
          {busy ? "Working…" : "Run simulation"}
        </button>
      </div>
      {(error || fieldError) && (
        <div className="alert" role="alert">
          <AlertCircle size={16} />
          {error || fieldError}
          <button onClick={() => setError("")} aria-label="Dismiss message">
            ×
          </button>
        </div>
      )}
      <div className={"workspace" + (compact ? " collapsed" : "")} inert={busy}>
        <aside className="palette">
          <div className="panel-title">
            {!compact && <h2>Node palette</h2>}
            <button
              className="icon-btn"
              aria-label="Toggle node palette"
              onClick={() => collapse(!compact)}
            >
              {compact ? <PanelLeftOpen /> : <PanelLeftClose />}
            </button>
          </div>
          <div className="palette-body">
            {kinds.map((k) => (
              <button
                key={k}
                className="palette-button"
                aria-label={"Add " + labels[k]}
                draggable
                onDragStart={(e) => {
                  e.dataTransfer.setData("application/flowlab", k);
                  e.dataTransfer.effectAllowed = "copy";
                }}
                onClick={() => add(k)}
              >
                <KindIcon kind={k} />
                {!compact && (
                  <>
                    <span>
                      <strong>{labels[k]}</strong>
                      <small>{help[k]}</small>
                    </span>
                    <GripVertical size={12} />
                  </>
                )}
              </button>
            ))}
          </div>
          {!compact && (
            <small className="palette-tip">
              Drag onto the canvas or click to add.
            </small>
          )}
        </aside>
        <Canvas
          graph={graph}
          selected={selected}
          select={select}
          add={add}
          connect={connect}
          remove={remove}
          notice={setError}
          move={(positions) =>
            change({
              ...graph,
              nodes: graph.nodes.map((n) =>
                positions.has(n.id)
                  ? { ...n, position: positions.get(n.id)! }
                  : n,
              ),
            })
          }
        />
        <aside className="inspector">
          <div className="tabs">
            <button
              className={mode === "node" ? "active" : ""}
              onClick={() => setMode("node")}
            >
              <SlidersHorizontal />
              Inspector
            </button>
            <button
              className={mode === "run" ? "active" : ""}
              onClick={() => {
                if (!fieldError) setMode("run");
              }}
            >
              <Settings2 />
              Run setup
            </button>
          </div>
          <div className="panel-body">
            {mode === "run" ? (
              <>
                <h2>Simulation inputs</h2>
                <label>
                  Run input
                  <textarea
                    spellCheck={false}
                    value={input}
                    onChange={(e) => setInput(e.target.value)}
                  />
                </label>
                <label>
                  Force action failure
                  <select
                    value={fail}
                    onChange={(e) => setFail(e.target.value)}
                  >
                    <option value="">None</option>
                    {graph.nodes
                      .filter((n) => n.type === "action")
                      .map((n) => (
                        <option key={n.id} value={n.id}>
                          {n.label}
                        </option>
                      ))}
                  </select>
                </label>
                <p className="hint">
                  Applies to the next run. Saved action outcomes stay intact.
                </p>
              </>
            ) : node ? (
              <Inspector
                key={node.id}
                node={node}
                graph={graph}
                update={(next) =>
                  change({
                    ...graph,
                    nodes: graph.nodes.map((n) =>
                      n.id === next.id ? next : n,
                    ),
                  })
                }
                remove={() => remove([node.id], [])}
                connect={connect}
                disconnect={(id) =>
                  change({
                    ...graph,
                    edges: graph.edges.filter((e) => e.id !== id),
                  })
                }
                error={setFieldError}
              />
            ) : edge ? (
              <>
                <h2>Connection</h2>
                <p>
                  {graph.nodes.find((n) => n.id === edge.source)?.label} ·{" "}
                  {edge.sourcePort} →{" "}
                  {graph.nodes.find((n) => n.id === edge.target)?.label}
                </p>
                <button onClick={() => remove([], [edge.id])}>
                  <Trash2 />
                  Remove connection
                </button>
              </>
            ) : (
              <div className="inspect-empty">
                <SlidersHorizontal />
                <h3>Node properties</h3>
                <p>Select a node to inspect or edit its configuration.</p>
              </div>
            )}
            <section className="subsection">
              <div className="panel-title">
                <h3>Graph validation</h3>
                <button
                  className="link-btn"
                  onClick={() => perform("validate")}
                >
                  Check
                </button>
              </div>
              {report?.runnable ? (
                <p className="valid">
                  <Check size={14} />
                  Ready to run
                </p>
              ) : report && (inspected || report.issues.length > 0) ? (
                <ul className="issues">
                  {report.issues.map((issue, i) => (
                    <li key={i}>
                      <button
                        onClick={() =>
                          select(issue.nodeId ?? issue.edgeId ?? null)
                        }
                      >
                        {issue.message}
                      </button>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="hint">Check the current draft before running.</p>
              )}
            </section>
          </div>
        </aside>
      </div>
    </main>
  );
}
