import { useRef, useState } from "react";
import { Trash2, Unplug } from "lucide-react";
import { exactInteger } from "./fields";
import { KindIcon } from "./shared";
import {
  labels,
  parseFields,
  ports,
  type Config,
  type Graph,
  type GraphNode,
} from "./model";

export function JsonField({
  label,
  value,
  onValid,
  onError,
}: {
  label: string;
  value: object;
  onValid: (v: ReturnType<typeof parseFields>) => void;
  onError: (s: string) => void;
}) {
  const [text, setText] = useState(() => JSON.stringify(value, null, 2)),
    [invalid, setInvalid] = useState("");
  return (
    <label>
      {label}
      <textarea
        spellCheck={false}
        value={text}
        aria-invalid={!!invalid}
        onChange={(e) => {
          setText(e.target.value);
          try {
            const fields = parseFields(e.target.value);
            onValid(fields);
            setInvalid("");
            onError("");
          } catch (cause) {
            const s =
              cause instanceof Error ? cause.message : "Invalid fields.";
            setInvalid(s);
            onError(s);
          }
        }}
      />
      {invalid && <small role="alert">{invalid}</small>}
    </label>
  );
}
function IntegerInput({
  value,
  duration,
  change,
  error,
}: {
  value?: number;
  duration?: boolean;
  change: (v: number | undefined) => void;
  error: (s: string) => void;
}) {
  const [raw, setRaw] = useState(String(value ?? ""));
  return (
    <input
      inputMode="decimal"
      value={raw}
      onChange={(event) => {
        const text = event.target.value;
        setRaw(text);
        try {
          const integer = text === "" ? undefined : exactInteger(text);
          if (!duration && integer === undefined)
            throw Error("Enter an integer.");
          if (
            duration &&
            integer !== undefined &&
            (integer < 0 || integer > 86400000)
          )
            throw Error("Duration must be 0–86400000 ms.");
          change(integer);
          error("");
        } catch (cause) {
          error(cause instanceof Error ? cause.message : "Invalid integer.");
        }
      }}
    />
  );
}
function ActionPolicy({
  config,
  set,
  fieldError,
}: {
  config: Config;
  set: (changes: Partial<Config>) => void;
  fieldError: (key: string, message: string) => void;
}) {
  const policy = config.policy ?? {};
  const patch = (change: Partial<NonNullable<Config["policy"]>>) =>
    set({ policy: { ...policy, ...change } });
  const compensation = config.compensation;
  return (
    <section className="subsection">
      <h3>Action policy</h3>
      <label>
        Maximum attempts
        <select
          value={policy.maxAttempts ?? 1}
          onChange={(e) => patch({ maxAttempts: Number(e.target.value) })}
        >
          {[1, 2, 3, 4, 5].map((n) => (
            <option key={n}>{n}</option>
          ))}
        </select>
      </label>
      <label>
        Initial simulated failures
        <select
          value={policy.transientFailures ?? 0}
          onChange={(e) => patch({ transientFailures: Number(e.target.value) })}
        >
          {[0, 1, 2, 3, 4, 5].map((n) => (
            <option key={n}>{n}</option>
          ))}
        </select>
      </label>
      <label>
        Attempt timeout (ms, optional)
        <IntegerInput
          duration
          value={policy.timeoutMs}
          change={(timeoutMs) => patch({ timeoutMs })}
          error={(s) => fieldError("timeout", s)}
        />
      </label>
      <label>
        Backoff
        <select
          value={policy.backoffMode ?? "fixed"}
          onChange={(e) => {
            if (e.target.value === "fixed") fieldError("cap", "");
            patch({
              backoffMode: e.target.value === "fixed" ? "fixed" : "exponential",
            });
          }}
        >
          <option value="fixed">Fixed</option>
          <option value="exponential">Capped exponential</option>
        </select>
      </label>
      <label>
        Initial backoff (ms)
        <IntegerInput
          duration
          value={policy.backoffMs ?? 0}
          change={(backoffMs) => patch({ backoffMs })}
          error={(s) => fieldError("backoff", s)}
        />
      </label>
      {policy.backoffMode === "exponential" && (
        <label>
          Backoff cap (ms)
          <IntegerInput
            duration
            value={policy.backoffCapMs ?? 86400000}
            change={(backoffCapMs) => patch({ backoffCapMs })}
            error={(s) => fieldError("cap", s)}
          />
        </label>
      )}
      <label>
        Compensation
        <select
          value={compensation?.outcome ?? "none"}
          onChange={(e) => {
            if (e.target.value === "none")
              fieldError("compensationDuration", "");
            set({
              compensation:
                e.target.value === "none"
                  ? undefined
                  : {
                      durationMs: compensation?.durationMs ?? 0,
                      outcome:
                        e.target.value === "failed" ? "failed" : "succeeded",
                    },
            });
          }}
        >
          <option value="none">None</option>
          <option value="succeeded">Succeeds</option>
          <option value="failed">Fails</option>
        </select>
      </label>
      {compensation && (
        <label>
          Compensation duration (ms)
          <IntegerInput
            duration
            value={compensation.durationMs}
            change={(value) =>
              set({ compensation: { ...compensation, durationMs: value ?? 0 } })
            }
            error={(s) => fieldError("compensationDuration", s)}
          />
        </label>
      )}
    </section>
  );
}

interface Props {
  node: GraphNode;
  graph: Graph;
  update: (node: GraphNode) => void;
  remove: () => void;
  connect: (source: string, port: string, target: string) => void;
  disconnect: (id: string) => void;
  error: (s: string) => void;
}
export function Inspector({
  node,
  graph,
  update,
  remove,
  connect,
  disconnect,
  error,
}: Props) {
  const invalid = useRef(new Map<string, string>());
  function fieldError(key: string, reason: string) {
    if (reason) invalid.current.set(key, reason);
    else invalid.current.delete(key);
    error([...invalid.current.values()].join(" "));
  }
  const c = node.config;
  const set = (patch: Partial<Config>) =>
    update({ ...node, config: { ...c, ...patch } });
  return (
    <>
      <div className="inspector-heading">
        <KindIcon kind={node.type} />
        <strong>{labels[node.type]} properties</strong>
      </div>
      <label>
        Node label
        <input
          value={node.label}
          onChange={(e) => update({ ...node, label: e.target.value })}
        />
      </label>
      {(node.type === "action" || node.type === "delay") && (
        <label>
          Duration (ms)
          <IntegerInput
            duration
            value={c.durationMs}
            change={(durationMs) => set({ durationMs })}
            error={(reason) => fieldError("duration", reason)}
          />
        </label>
      )}
      {graph.schemaVersion === 3 && node.type === "action" && (
        <ActionPolicy config={c} set={set} fieldError={fieldError} />
      )}
      {node.type === "fork" && (
        <>
          <label>
            Paired Join
            <select
              value={c.joinId ?? ""}
              onChange={(e) => set({ joinId: e.target.value || undefined })}
            >
              <option value="">Choose Join…</option>
              {graph.nodes
                .filter((n) => n.type === "join")
                .map((n) => (
                  <option key={n.id} value={n.id}>
                    {n.label}
                  </option>
                ))}
            </select>
          </label>
          <h3>Named branches</h3>
          {(c.branches ?? []).map((branch, index) => {
            const connected = graph.edges.some(
              (e) => e.source === node.id && e.sourcePort === branch,
            );
            return (
              <label key={index}>
                Branch {index + 1}
                <div className="inline">
                  <input
                    aria-label={"Branch " + (index + 1)}
                    disabled={connected}
                    value={branch}
                    onChange={(e) =>
                      set({
                        branches: c.branches!.map((p, i) =>
                          i === index ? e.target.value : p,
                        ),
                      })
                    }
                  />
                  <button
                    aria-label={"Remove branch " + (index + 1)}
                    disabled={connected || c.branches!.length <= 2}
                    onClick={() =>
                      set({
                        branches: c.branches!.filter((_, i) => i !== index),
                      })
                    }
                  >
                    Remove
                  </button>
                </div>
              </label>
            );
          })}
          <p className="hint">
            Use lowercase branch names. Disconnect a branch to rename it.
          </p>
          <button
            disabled={(c.branches?.length ?? 0) >= 8}
            onClick={() => {
              const branches = c.branches ?? [];
              let i = 1;
              while (branches.includes("branch" + i)) i++;
              set({ branches: [...branches, "branch" + i] });
            }}
          >
            Add branch
          </button>
        </>
      )}
      {node.type === "action" && (
        <>
          <label>
            Action outcome
            <select
              value={c.outcome ?? ""}
              onChange={(e) =>
                set({ outcome: e.target.value as Config["outcome"] })
              }
            >
              <option value="" disabled>
                Choose outcome
              </option>
              <option value="succeeded">Succeed</option>
              <option value="failed">Fail</option>
            </select>
          </label>
          {c.outcome === "failed" && (
            <label>
              Failure message
              <input
                value={c.failureMessage ?? ""}
                onChange={(e) =>
                  set({ failureMessage: e.target.value || undefined })
                }
              />
            </label>
          )}
          <JsonField
            label="Fixed output"
            value={c.output ?? {}}
            onValid={(output) => set({ output })}
            onError={(reason) => fieldError("output", reason)}
          />
        </>
      )}
      {node.type === "condition" && (
        <>
          <label>
            Read from
            <select
              value={
                c.source?.kind === "action"
                  ? "action:" + c.source.nodeId
                  : "input"
              }
              onChange={(e) =>
                set({
                  source:
                    e.target.value === "input"
                      ? { kind: "input" }
                      : { kind: "action", nodeId: e.target.value.slice(7) },
                })
              }
            >
              <option value="input">Run input</option>
              {graph.nodes
                .filter((n) => n.type === "action")
                .map((n) => (
                  <option key={n.id} value={"action:" + n.id}>
                    {n.label} output
                  </option>
                ))}
            </select>
          </label>
          <label>
            Field name
            <input
              value={c.field ?? ""}
              onChange={(e) => set({ field: e.target.value || undefined })}
            />
          </label>
          <label>
            Comparison
            <select
              value={c.operator ?? "eq"}
              onChange={(e) =>
                set({ operator: e.target.value as Config["operator"] })
              }
            >
              {Object.entries({
                eq: "Equals",
                ne: "Does not equal",
                lt: "Less than",
                lte: "Less than or equal",
                gt: "Greater than",
                gte: "Greater than or equal",
              }).map(([v, label]) => (
                <option key={v} value={v}>
                  {label}
                </option>
              ))}
            </select>
          </label>
          <label>
            Value type
            <select
              value={typeof (c.literal ?? true)}
              onChange={(e) => {
                fieldError("literal", "");
                set({
                  literal:
                    e.target.value === "boolean"
                      ? true
                      : e.target.value === "number"
                        ? 0
                        : "",
                });
              }}
            >
              <option value="boolean">Boolean</option>
              <option value="string">Text</option>
              <option value="number">Integer</option>
            </select>
          </label>
          <label>
            Compare with
            {typeof (c.literal ?? true) === "boolean" ? (
              <select
                value={String(c.literal ?? true)}
                onChange={(e) => set({ literal: e.target.value === "true" })}
              >
                <option>true</option>
                <option>false</option>
              </select>
            ) : typeof c.literal === "number" ? (
              <IntegerInput
                value={c.literal}
                change={(literal) => set({ literal })}
                error={(reason) => fieldError("literal", reason)}
              />
            ) : (
              <input
                value={String(c.literal ?? "")}
                onChange={(e) => set({ literal: e.target.value })}
              />
            )}
          </label>
        </>
      )}
      {ports(node.type, node.config).length > 0 && (
        <div className="subsection">
          <h3>Connections</h3>
          {ports(node.type, node.config).map((port) => {
            const edge = graph.edges.find(
              (e) => e.source === node.id && e.sourcePort === port,
            );
            return (
              <label key={port}>
                {port} output
                <div className="inline">
                  <select
                    aria-label={port + " destination"}
                    value={edge?.target ?? ""}
                    onChange={(e) => connect(node.id, port, e.target.value)}
                    disabled={!!edge}
                  >
                    <option value="">Choose node…</option>
                    {graph.nodes
                      .filter((n) => n.type !== "start" && n.id !== node.id)
                      .map((n) => (
                        <option key={n.id} value={n.id}>
                          {n.label}
                        </option>
                      ))}
                  </select>
                  {edge && (
                    <button
                      className="icon-btn"
                      aria-label={"Disconnect " + port}
                      onClick={() => disconnect(edge.id)}
                    >
                      <Unplug />
                    </button>
                  )}
                </div>
              </label>
            );
          })}
        </div>
      )}
      <button className="text-danger" onClick={remove}>
        <Trash2 />
        Remove node
      </button>
    </>
  );
}
