import { useEffect, useRef, useState } from "react";
import {
  ArrowRight,
  Copy,
  GitBranch,
  Layers2,
  Plus,
  Search,
  Trash2,
  Workflow as FlowIcon,
} from "lucide-react";
import { api, format, studioLink } from "./api";
import { KindIcon, Remote, StatusLabel } from "./shared";
import {
  message,
  time,
  type RunSummary,
  type Summary,
  type Workflow,
} from "./model";

const templates: Record<string, string> =
  format === 3
    ? {
        "retry-payment": "Retry payment",
        "payment-reservation": "Payment and reservation",
      }
    : format === 2
      ? { "order-fulfillment": "Order fulfillment" }
      : {
          "payment-processing": "Payment processing",
          "order-processing": "Order processing",
          "notification-delivery": "Notification delivery",
          "user-registration": "User registration",
          "document-approval": "Document approval",
        };
const featured =
  format === 3
    ? "retry-payment"
    : format === 2
      ? "order-fulfillment"
      : "payment-processing";
function FormatLinks({ path }: { path: string }) {
  return (
    <nav className="format-links" aria-label="Workflow format">
      <a
        href={studioLink(path, 1)}
        aria-current={format === 1 ? "page" : undefined}
      >
        Sequential
      </a>
      <a
        href={studioLink(path, 2)}
        aria-current={format === 2 ? "page" : undefined}
      >
        Parallel
      </a>
      <a
        href={studioLink(path, 3)}
        aria-current={format === 3 ? "page" : undefined}
      >
        Reliability
      </a>
    </nav>
  );
}
function PaymentPreview() {
  return (
    <div className="preview" aria-hidden="true">
      <div className="preview-node">
        <KindIcon kind="action" />
        Authorize
      </div>
      <span className="wire" />
      <div className="preview-node">
        <KindIcon kind="condition" />
        Approved?
      </div>
      <div className="fork" />
      <div className="preview-ends">
        <span>Approved</span>
        <span>Declined</span>
      </div>
    </div>
  );
}

export function Library() {
  const [mode, setMode] = useState<"create" | "delete" | null>(null),
    [chosen, choose] = useState<Summary | null>(null);
  const [example, setExample] = useState(featured),
    [name, setName] = useState(templates[featured]!),
    [filter, setFilter] = useState("");
  const [version, refresh] = useState(0),
    [error, setError] = useState(""),
    [busy, setBusy] = useState(false);
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    if (mode) dialog.current?.showModal();
    else dialog.current?.close();
  }, [mode]);
  function openCreate(template: string) {
    setError("");
    setExample(template);
    setName(template ? templates[template]! : "Untitled workflow");
    setMode("create");
  }
  async function act(action: () => Promise<void>) {
    setBusy(true);
    setError("");
    try {
      await action();
    } catch (e) {
      setError(message(e));
    } finally {
      setBusy(false);
    }
  }
  const create = async () => {
    const wf = await api<Workflow>("/workflows", "POST", {
      name,
      ...(example ? { exampleId: example } : {}),
    });
    location.assign(studioLink("/workflows/" + wf.id));
  };
  return (
    <main className="listing">
      <div className="section-title">
        <div>
          <div className="eyebrow">Workspace</div>
          <h1>Workflow library</h1>
        </div>
        <button className="primary" onClick={() => openCreate("")}>
          <Plus />
          New workflow
        </button>
      </div>
      <FormatLinks path="/workflows" />
      <article className="example">
        <div>
          <div className="eyebrow">
            <GitBranch size={14} />
            Example workflow
          </div>
          <h2>{templates[featured]}</h2>
          <p>
            {format === 3
              ? "Inspect a payment retry, its virtual backoff and the successful second attempt."
              : format === 2
                ? "Reserve inventory and authorize payment in parallel, then inspect when fulfillment can begin."
                : "Inspect an authorization decision or force a payment failure."}
          </p>
          <button onClick={() => openCreate(featured)}>
            {format === 3
              ? "Use retry example"
              : format === 2
                ? "Use fulfillment example"
                : "Use payment example"}{" "}
            <ArrowRight />
          </button>
        </div>
        {format === 1 && <PaymentPreview />}
      </article>
      <div className="section-title small">
        <h2>Your workflows</h2>
        <label className="search">
          <Search size={15} />
          <input
            aria-label="Search workflows"
            placeholder="Find workflow…"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
          />
        </label>
      </div>
      {error && !mode && <p role="alert">{error}</p>}
      <Remote<Summary[]> key={version} path="/workflows">
        {(rows) => (
          <div className="table-wrap">
            {rows.length === 0 ? (
              <div className="empty">
                <Layers2 />
                <h3>Your library is empty</h3>
                <p>Create a workflow or start with the example above.</p>
              </div>
            ) : (
              <table>
                <thead>
                  <tr>
                    <th>Workflow</th>
                    <th>Revision</th>
                    <th>Nodes</th>
                    <th>Last modified</th>
                    <th>Actions</th>
                  </tr>
                </thead>
                <tbody>
                  {rows
                    .filter((w) =>
                      w.name.toLowerCase().includes(filter.toLowerCase()),
                    )
                    .map((w) => (
                      <tr key={w.id}>
                        <td>
                          <a
                            className="row-name"
                            href={studioLink("/workflows/" + w.id)}
                          >
                            <FlowIcon size={17} />
                            {w.name}
                          </a>
                        </td>
                        <td>r{w.revision}</td>
                        <td>{w.nodeCount}</td>
                        <td>{time(w.updatedAt)}</td>
                        <td>
                          <button
                            className="icon-btn"
                            aria-label={"Duplicate " + w.name}
                            disabled={busy}
                            onClick={() =>
                              act(async () => {
                                await api(
                                  "/workflows/" + w.id + "/duplicate",
                                  "POST",
                                  { expectedRevision: w.revision },
                                );
                                refresh((v) => v + 1);
                              })
                            }
                          >
                            <Copy />
                          </button>
                          <button
                            className="icon-btn"
                            aria-label={"Delete " + w.name}
                            onClick={() => {
                              choose(w);
                              setError("");
                              setMode("delete");
                            }}
                          >
                            <Trash2 />
                          </button>
                        </td>
                      </tr>
                    ))}
                </tbody>
              </table>
            )}
            {rows.length > 0 &&
              !rows.some((w) =>
                w.name.toLowerCase().includes(filter.toLowerCase()),
              ) && <p className="empty">No matching workflows.</p>}
          </div>
        )}
      </Remote>
      <dialog ref={dialog} onCancel={() => setMode(null)}>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void act(async () => {
              if (mode === "create") await create();
              else if (chosen) {
                await api(
                  "/workflows/" +
                    chosen.id +
                    "?expectedRevision=" +
                    chosen.revision,
                  "DELETE",
                );
                setMode(null);
                refresh((v) => v + 1);
              }
            });
          }}
        >
          <h2>{mode === "delete" ? "Delete workflow?" : "Create workflow"}</h2>
          {mode === "delete" ? (
            <p>
              Remove “{chosen?.name}” from your library. Its recorded runs
              remain in history.
            </p>
          ) : (
            <>
              <label>
                Starting point
                <select
                  value={example}
                  onChange={(e) => {
                    setExample(e.target.value);
                    setName(templates[e.target.value] ?? "Untitled workflow");
                  }}
                >
                  <option value="">Blank canvas</option>
                  {Object.entries(templates).map(([id, label]) => (
                    <option key={id} value={id}>
                      {label}
                    </option>
                  ))}
                </select>
              </label>
              <label>
                Workflow name
                <input
                  autoFocus
                  required
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                />
              </label>
            </>
          )}
          {error && <p role="alert">{error}</p>}
          <footer>
            <button type="button" disabled={busy} onClick={() => setMode(null)}>
              Cancel
            </button>
            <button
              className={mode === "delete" ? "danger" : "primary"}
              disabled={busy || (mode === "create" && !name.trim())}
            >
              {mode === "delete" ? "Delete workflow" : "Create workflow"}
            </button>
          </footer>
        </form>
      </dialog>
    </main>
  );
}

export function History() {
  const [filter, setFilter] = useState("all"),
    [search, setSearch] = useState("");
  return (
    <main className="listing">
      <div className="eyebrow">Workspace</div>
      <h1>Run history</h1>
      <FormatLinks path="/runs" />
      <div className="section-title small">
        <label className="search">
          <Search size={15} />
          <input
            aria-label="Search run history"
            placeholder="Find workflow…"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
        </label>
        <select
          aria-label="Run status"
          value={filter}
          onChange={(e) => setFilter(e.target.value)}
        >
          <option value="all">All statuses</option>
          <option value="succeeded">Succeeded</option>
          <option value="failed">Failed</option>
        </select>
      </div>
      <Remote<RunSummary[]> path="/runs">
        {(rows) => {
          const shown = rows.filter(
            (r) =>
              (filter === "all" || filter === r.status) &&
              r.workflowName.toLowerCase().includes(search.toLowerCase()),
          );
          return (
            <div className="table-wrap">
              {shown.length ? (
                <table>
                  <thead>
                    <tr>
                      <th>Workflow snapshot</th>
                      <th>Status</th>
                      <th>Virtual time</th>
                      <th>Recorded</th>
                    </tr>
                  </thead>
                  <tbody>
                    {shown.map((r) => (
                      <tr key={r.id}>
                        <td>
                          <a
                            className="row-name"
                            href={studioLink("/runs/" + r.id)}
                          >
                            {r.workflowName} <small>r{r.revision}</small>
                          </a>
                        </td>
                        <td>
                          <StatusLabel status={r.status} />
                        </td>
                        <td className="mono">{r.virtualDurationMs} ms</td>
                        <td>{time(r.createdAt)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              ) : (
                <div className="empty">
                  <h3>
                    {rows.length ? "No matching runs" : "No runs recorded"}
                  </h3>
                  <p>
                    {rows.length
                      ? "Change the filters to see more results."
                      : "Run a workflow to inspect its snapshot here."}
                  </p>
                </div>
              )}
            </div>
          );
        }}
      </Remote>
    </main>
  );
}
