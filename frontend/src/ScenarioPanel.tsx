import { useEffect, useState } from "react";
import { api } from "./api";
import { exactInteger } from "./fields";
import {
  message,
  type Scenario,
  type ScenarioRule,
  type ExperimentRef,
  type GraphNode,
} from "./model";

type NumericField =
  | "failureBps"
  | "durationMs"
  | "minDurationMs"
  | "maxDurationMs";
const numbers: Record<NumericField, string> = {
  failureBps: "Failure probability (basis points)",
  durationMs: "Fixed duration (ms)",
  minDurationMs: "Minimum sampled duration (ms)",
  maxDurationMs: "Maximum sampled duration (ms)",
};
type RuleDraft = Pick<ScenarioRule, "actionId" | "attempt" | "outcome"> &
  Partial<Record<NumericField, string>>;
const keys = Object.keys(numbers) as NumericField[];
function draft(rule: ScenarioRule): RuleDraft {
  return {
    actionId: rule.actionId,
    attempt: rule.attempt,
    outcome: rule.outcome,
    ...Object.fromEntries(
      keys
        .filter((k) => rule[k] !== undefined)
        .map((k) => [k, String(rule[k])]),
    ),
  };
}
function serialize(rule: RuleDraft): ScenarioRule {
  const result: ScenarioRule = {
    actionId: rule.actionId,
    attempt: rule.attempt,
    outcome: rule.outcome,
  };
  for (const key of keys)
    if (rule[key]) {
      const v = exactInteger(rule[key]);
      if (v < 0 || v > (key === "failureBps" ? 10000 : 86400000))
        throw Error(numbers[key] + " is outside its range.");
      result[key] = v;
    }
  return result;
}
export interface ScenarioSelection {
  ref?: ExperimentRef;
  blocked: boolean;
}
export function ScenarioPanel({
  workflowId,
  nodes,
  onChange,
}: {
  workflowId: string;
  nodes: GraphNode[];
  onChange: (s: ScenarioSelection) => void;
}) {
  const path = "/workflows/" + workflowId + "/scenarios";
  const [rows, setRows] = useState<Scenario[]>([]),
    [selected, select] = useState("");
  const [editing, edit] = useState(false),
    [name, setName] = useState(""),
    [rules, setRules] = useState<RuleDraft[]>([]);
  const [seed, setSeed] = useState(() =>
      crypto.randomUUID().replaceAll("-", "").slice(16),
    ),
    [error, setError] = useState(""),
    [busy, setBusy] = useState(false);
  const active = rows.find((r) => r.scenarioId === selected),
    actions = nodes.filter((n) => n.type === "action");
  useEffect(() => {
    let live = true;
    api<Scenario[]>(path)
      .then((r) => {
        if (live) setRows(r);
      })
      .catch((e) => {
        if (live) setError(message(e));
      });
    return () => {
      live = false;
    };
  }, [path]);
  const validSeed = /^[0-9a-f]{16}$/.test(seed) && seed.length === 16;
  useEffect(() => {
    onChange({
      blocked: editing || busy || (!!active && !validSeed),
      ref: active
        ? { scenarioId: active.scenarioId, revision: active.revision, seed }
        : undefined,
    });
  }, [active, seed, editing, busy, onChange, validSeed]);
  function newRule(): RuleDraft {
    return { actionId: actions[0]?.id ?? "", attempt: 1 };
  }
  function start(row?: Scenario) {
    select(row?.scenarioId ?? "");
    setName(row?.name ?? "");
    setRules(row ? row.rules.map(draft) : [newRule()]);
    edit(true);
    setError("");
  }
  function patch(index: number, change: Partial<RuleDraft>) {
    setRules(rules.map((r, i) => (i === index ? { ...r, ...change } : r)));
  }
  async function save() {
    setBusy(true);
    setError("");
    try {
      const saved = await api<Scenario>(
        active ? path + "/" + active.scenarioId : path,
        active ? "PUT" : "POST",
        {
          name,
          rules: rules.map(serialize),
          ...(active ? { expectedRevision: active.revision } : {}),
        },
      );
      setRows([
        ...rows.filter((r) => r.scenarioId !== saved.scenarioId),
        saved,
      ]);
      select(saved.scenarioId);
      edit(false);
    } catch (e) {
      setError(message(e));
    } finally {
      setBusy(false);
    }
  }
  async function remove() {
    if (!active) return;
    setBusy(true);
    setError("");
    try {
      await api(
        path + "/" + active.scenarioId + "?expectedRevision=" + active.revision,
        "DELETE",
      );
      setRows(rows.filter((r) => r !== active));
      select("");
    } catch (e) {
      setError(message(e));
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="subsection">
      <h3>Scenario</h3>
      <fieldset disabled={busy} className="experiment-controls">
        {!editing ? (
          <>
            <label>
              Saved scenario
              <select
                value={selected}
                onChange={(e) => {
                  select(e.target.value);
                  setError("");
                }}
              >
                <option value="">None</option>
                {rows.map((r) => (
                  <option key={r.scenarioId} value={r.scenarioId}>
                    {r.name} · r{r.revision}
                  </option>
                ))}
              </select>
            </label>
            <div className="inline">
              <button onClick={() => start()} disabled={!actions.length}>
                New scenario
              </button>
              {active && (
                <>
                  <button onClick={() => start(active)}>Edit scenario</button>
                  <button onClick={remove}>Delete scenario</button>
                </>
              )}
            </div>
            {active && (
              <label>
                Experiment seed
                <input
                  value={seed}
                  onChange={(e) => setSeed(e.target.value)}
                  aria-invalid={!validSeed}
                />
                {!validSeed && (
                  <small>Enter 16 lowercase hexadecimal digits.</small>
                )}
              </label>
            )}
          </>
        ) : (
          <>
            <label>
              Scenario name
              <input
                value={name}
                maxLength={128}
                onChange={(e) => setName(e.target.value)}
              />
            </label>
            {rules.map((r, i) => (
              <fieldset key={i}>
                <legend>Rule {i + 1}</legend>
                <label>
                  Target action
                  <select
                    value={r.actionId}
                    onChange={(e) => patch(i, { actionId: e.target.value })}
                  >
                    {actions.map((a) => (
                      <option key={a.id} value={a.id}>
                        {a.label}
                      </option>
                    ))}
                  </select>
                </label>
                <label>
                  Attempt number
                  <select
                    value={r.attempt}
                    onChange={(e) =>
                      patch(i, { attempt: Number(e.target.value) })
                    }
                  >
                    {[1, 2, 3, 4, 5].map((n) => (
                      <option key={n}>{n}</option>
                    ))}
                  </select>
                </label>
                <label>
                  Outcome override
                  <select
                    value={r.outcome ?? ""}
                    onChange={(e) =>
                      patch(i, {
                        outcome:
                          e.target.value === "failed"
                            ? "failed"
                            : e.target.value === "succeeded"
                              ? "succeeded"
                              : undefined,
                      })
                    }
                  >
                    <option value="">Use configured or sampled outcome</option>
                    <option value="succeeded">Force success</option>
                    <option value="failed">Force failure</option>
                  </select>
                </label>
                {keys.map((k) => (
                  <label key={k}>
                    {numbers[k]}
                    <input
                      inputMode="numeric"
                      value={r[k] ?? ""}
                      onChange={(e) => patch(i, { [k]: e.target.value })}
                    />
                  </label>
                ))}
                {rules.length > 1 && (
                  <button
                    onClick={() => setRules(rules.filter((_, j) => i !== j))}
                  >
                    Remove rule
                  </button>
                )}
              </fieldset>
            ))}
            <p className="hint">
              100 basis points is 1%. A fixed duration or outcome overrides
              sampling for that field.
            </p>
            <button
              disabled={rules.length >= 64}
              onClick={() => setRules([...rules, newRule()])}
            >
              Add rule
            </button>
            <button disabled={!name.trim()} onClick={save}>
              Save scenario
            </button>
            <button
              onClick={() => {
                edit(false);
                setError("");
                api<Scenario[]>(path)
                  .then(setRows)
                  .catch((e) => setError(message(e)));
              }}
            >
              Discard scenario edits
            </button>
          </>
        )}
      </fieldset>
      {error && <p role="alert">{error}</p>}
    </section>
  );
}
