export type Kind =
  | "start"
  | "action"
  | "condition"
  | "delay"
  | "end"
  | "fork"
  | "join";
export type Scalar = string | boolean | number;
export type Fields = Record<string, Scalar>;
export type Source = { kind: "input" } | { kind: "action"; nodeId: string };
export type Status = "succeeded" | "failed";
export interface Config {
  policy?: {
    maxAttempts?: number;
    transientFailures?: number;
    timeoutMs?: number;
    backoffMs?: number;
    backoffCapMs?: number;
    backoffMode?: "fixed" | "exponential";
  };
  compensation?: { durationMs: number; outcome: Status };
  branches?: string[];
  joinId?: string;
  durationMs?: number;
  outcome?: Status;
  output?: Fields;
  failureMessage?: string;
  source?: Source;
  field?: string;
  operator?: "eq" | "ne" | "lt" | "lte" | "gt" | "gte";
  literal?: Scalar;
}
export interface GraphNode {
  id: string;
  type: Kind;
  label: string;
  position: { x: number; y: number };
  config: Config;
}
export interface Link {
  id: string;
  source: string;
  sourcePort: string;
  target: string;
}
export interface Graph {
  schemaVersion: 1 | 2 | 3;
  nodes: GraphNode[];
  edges: Link[];
}
export interface Issue {
  message: string;
  code: string;
  path: string;
  nodeId?: string;
  edgeId?: string;
}
export interface Report {
  runnable: boolean;
  issues: Issue[];
}
export interface Snapshot {
  id: string;
  name: string;
  revision: number;
  definition: Graph;
}
export interface Workflow extends Snapshot {
  createdAt: string;
  updatedAt: string;
  validation: Report;
}
export interface Summary {
  id: string;
  name: string;
  revision: number;
  updatedAt: string;
  nodeCount: number;
}
export interface Decision {
  source: Source;
  field: string;
  literal: Scalar;
  operator: string;
  observed?: Scalar;
  result?: boolean;
}
export interface ScenarioRule {
  actionId: string;
  attempt: number;
  outcome?: Status;
  failureBps?: number;
  durationMs?: number;
  minDurationMs?: number;
  maxDurationMs?: number;
}
export interface Scenario {
  scenarioId: string;
  revision: number;
  name: string;
  rules: ScenarioRule[];
}
export interface ExperimentRef {
  scenarioId: string;
  revision: number;
  seed: string;
}
export interface Event {
  injection?: {
    rule: ScenarioRule;
    durationMs?: number;
    failureDraw?: number;
    outcome?: Status;
  };
  seq: number;
  atMs: number;
  type:
    | "run_started"
    | "node_entered"
    | "node_completed"
    | "node_cancelled"
    | "node_failed"
    | "run_finished";
  nodeId?: string;
  durationMs?: number;
  edgeId?: string;
  edgeIds?: string[];
  phase?: "forward" | "attempt" | "backoff" | "compensation";
  attempt?: number;
  willRetry?: boolean;
  reason?: string;
  failureInstanceId?: string;
  compensationOutcome?: "unused" | "failed" | "succeeded";
  instanceId?: string;
  branch?: string[];
  predecessors?: string[];
  arrivals?: { branch: string; instanceId: string; atMs: number }[];
  output?: Fields;
  decision?: Decision;
  condition?: Decision;
  error?: { code: string; message: string };
  status?: Status;
}
export interface Run {
  experiment?: Scenario & ExperimentRef & { samplingVersion: 1 };
  id: string;
  workflow: Snapshot;
  engineVersion: string;
  traceFormatVersion?: 2 | 3;
  input: Fields;
  failActionId?: string;
  status: Status;
  virtualDurationMs: number;
  createdAt: string;
  trace: Event[];
}
export interface RunSummary {
  id: string;
  workflowId: string;
  workflowName: string;
  revision: number;
  status: Status;
  virtualDurationMs: number;
  createdAt: string;
}
export const kinds: Kind[] = ["start", "action", "condition", "delay", "end"];
export const parallelKinds: Kind[] = [...kinds, "fork", "join"];
export const labels: Record<Kind, string> = {
  start: "Start",
  action: "Action",
  condition: "Condition",
  delay: "Delay",
  end: "End",
  fork: "Fork",
  join: "Join",
};
export const ports = (kind: Kind, config?: Config) =>
  kind === "fork"
    ? (config?.branches ?? [])
    : kind === "condition"
      ? ["true", "false"]
      : kind === "end"
        ? []
        : ["next"];

export function connectionIssue(
  graph: Graph,
  source: string,
  port: string,
  target: string,
): string | null {
  const from = graph.nodes.find((n) => n.id === source),
    to = graph.nodes.find((n) => n.id === target);
  if (!from || !to || !ports(from.type, from.config).includes(port))
    return "Choose an available output and destination.";
  if (to.type === "start") return "Start cannot receive a connection.";
  if (graph.edges.some((e) => e.source === source && e.sourcePort === port))
    return "Disconnect the existing edge from this port first.";
  const seen = new Set<string>(),
    pending = [target];
  while (pending.length) {
    const id = pending.pop()!;
    if (id === source) return "This connection would create a cycle.";
    if (seen.has(id)) continue;
    seen.add(id);
    graph.edges
      .filter((e) => e.source === id)
      .forEach((e) => pending.push(e.target));
  }
  return null;
}
export function newNode(
  type: Kind,
  position: GraphNode["position"],
): GraphNode {
  const config: Config =
    type === "fork"
      ? { branches: ["first", "second"] }
      : type === "action"
        ? { durationMs: 100, outcome: "succeeded", output: {} }
        : type === "condition"
          ? { source: { kind: "input" }, operator: "eq", literal: true }
          : type === "delay"
            ? { durationMs: 1000 }
            : {};
  return {
    id: crypto.randomUUID(),
    type,
    label: labels[type],
    position,
    config,
  };
}
export { parseFields } from "./fields";
export function message(error: unknown) {
  return error instanceof Error ? error.message : "Request failed.";
}
export const time = (date: string) =>
  new Intl.DateTimeFormat(undefined, {
    month: "short",
    day: "numeric",
    hour: "numeric",
    minute: "2-digit",
  }).format(new Date(date));

export function phaseLabel(event?: Event) {
  switch (event?.phase) {
    case "attempt":
      return "Attempt " + event.attempt;
    case "backoff":
      return "Backoff before attempt " + event.attempt;
    case "compensation":
      return "Compensation";
    default:
      return "";
  }
}
