import { useMemo } from "react";
import {
  Background,
  BackgroundVariant,
  Controls,
  Handle,
  MarkerType,
  MiniMap,
  Position,
  ReactFlow,
  ReactFlowProvider,
  useReactFlow,
  type Edge,
  type Node,
  type NodeProps,
} from "@xyflow/react";
import "@xyflow/react/dist/style.css";
import { Check, GitBranch, X } from "lucide-react";
import { KindIcon } from "./shared";
import {
  connectionIssue,
  kinds,
  labels,
  ports,
  type Graph,
  type GraphNode,
  type Kind,
  type Event,
} from "./model";

type VisualNode = Node<
  { item: GraphNode; result?: Event; active: boolean },
  "studio"
>;
function Tile({ data, selected }: NodeProps<VisualNode>) {
  const { item, result } = data;
  const failed = result?.type === "node_failed";
  return (
    <div
      className={
        "tile " +
        item.type +
        (selected ? " selected" : "") +
        (result ? (failed ? " failed" : " visited") : "")
      }
      data-testid={"tile-" + item.id}
    >
      {item.type !== "start" && (
        <Handle
          type="target"
          position={Position.Left}
          aria-label={"Input of " + item.label}
        />
      )}
      <div className="tile-type">
        <KindIcon kind={item.type} />
        {labels[item.type]}
        {result && (failed ? <X size={13} /> : <Check size={13} />)}
      </div>
      <strong>{item.label}</strong>
      {item.type === "condition" ? (
        <div className="branch-labels">
          <span>True</span>
          <span>False</span>
        </div>
      ) : item.type === "action" || item.type === "delay" ? (
        <small>{item.config.durationMs ?? 0} ms</small>
      ) : null}
      {ports(item.type).map((p, i) => (
        <Handle
          key={p}
          id={p}
          type="source"
          position={Position.Right}
          aria-label={p + " output of " + item.label}
          style={{
            top: item.type === "condition" ? (i === 0 ? "34%" : "77%") : "50%",
          }}
        />
      ))}
    </div>
  );
}
const types = { studio: Tile };
interface Props {
  graph: Graph;
  selected: string | null;
  select: (id: string | null) => void;
  events?: Event[];
  move?: (items: Map<string, GraphNode["position"]>) => void;
  add?: (kind: Kind, pos: GraphNode["position"]) => void;
  connect?: (source: string, port: string, target: string) => void;
  remove?: (nodes: string[], edges: string[]) => void;
  selectedEdge?:string|null;
  selectEdge?:(id:string)=>void;
  notice?: (text: string) => void;
}
function Surface({
  graph,
  selected,
  select,
  events,
  move,
  add,
  connect,
  remove,
  notice, selectedEdge, selectEdge,
}: Props) {
  const { screenToFlowPosition } = useReactFlow();
  const results = useMemo(
    () =>
      new Map(
        events
          ?.filter(
            (e) => e.type === "node_completed" || e.type === "node_failed",
          )
          .map((e) => [e.nodeId, e]),
      ),
    [events],
  );
  const nodes = useMemo<VisualNode[]>(
    () =>
      graph.nodes.map((item) => ({
        id: item.id,
        type: "studio",
        position: item.position,
        selected: item.id === selected,
        data: {
          item,
          result: results.get(item.id),
          active: item.id === selected,
        },
        ariaLabel: item.label,
      })),
    [graph.nodes, selected, results],
  );
  const visited = new Set(events?.flatMap((e) => (e.edgeId ? [e.edgeId] : [])));
  const edges: Edge[] = graph.edges.map((e) => {
    const color = visited.has(e.id) ? "var(--accent)" : "var(--wire)";
    return {
      id: e.id,
      source: e.source,
      sourceHandle: e.sourcePort,
      target: e.target,
      type: "smoothstep",
      style: { stroke: color, strokeWidth: visited.has(e.id) ? 2.8 : 1.6 },
      markerEnd: { type: MarkerType.ArrowClosed, color },
      animated: false,
      selected: e.id === selectedEdge,
      interactionWidth: 24,
    };
  });
  return (
    <div
      className="canvas"
      onDragOver={(e) => {
        if (add) {
          e.preventDefault();
          e.dataTransfer.dropEffect = "copy";
        }
      }}
      onDrop={(e) => {
        e.preventDefault();
        const k = e.dataTransfer.getData("application/flowlab") as Kind;
        if (kinds.includes(k))
          add?.(k, screenToFlowPosition({ x: e.clientX, y: e.clientY }));
      }}
    >
      <ReactFlow<VisualNode, Edge>
        nodes={nodes}
        edges={edges}
        nodeTypes={types}
        fitView
        fitViewOptions={{ padding: 0.2, maxZoom: 1.05 }}
        minZoom={0.18}
        maxZoom={2}
        nodesDraggable={!!move}
        nodesConnectable={!!connect}
        deleteKeyCode={remove ? ["Backspace", "Delete"] : null}
        onNodeClick={(_, n) => select(n.id)}
        onEdgeClick={(_, e) => selectEdge?.(e.id)}
        onPaneClick={() => select(null)}
        onNodesChange={(changes) => {
          const moved = new Map<string, GraphNode["position"]>();
          for (const change of changes)
            if (change.type === "position" && change.position)
              moved.set(change.id, change.position);
          if (moved.size) move?.(moved);
        }}
        onDelete={({ nodes, edges }) =>
          remove?.(
            nodes.map((n) => n.id),
            edges.map((e) => e.id),
          )
        }
        onConnect={(c) =>
          connect?.(c.source, c.sourceHandle ?? "next", c.target)
        }
        onConnectEnd={(_, state) => {
          if (state.fromNode && state.toNode && !state.isValid)
            notice?.(
              connectionIssue(
                graph,
                state.fromNode.id,
                state.fromHandle?.id ?? "next",
                state.toNode.id,
              ) ?? "Connect an output to an input.",
            );
        }}
        proOptions={{ hideAttribution: false }}
      >
        <Background
          variant={BackgroundVariant.Dots}
          gap={18}
          size={1}
          color="var(--dot)"
        />
        <Controls showInteractive={false} />
        <MiniMap
          pannable
          zoomable
          nodeColor={(n) => (results.has(n.id) ? "#77ac96" : "#a2a7c3")}
          maskColor="rgba(146,150,166,.10)"
        />
      </ReactFlow>
      {!nodes.length && (
        <div className="canvas-empty">
          <GitBranch />
          <strong>Add your first node</strong>
          <span>Drag Start from the palette or click its name.</span>
        </div>
      )}
      <span className="canvas-count">
        {nodes.length} nodes · {edges.length} connections
      </span>
    </div>
  );
}
export function Canvas(props: Props) {
  return (
    <ReactFlowProvider>
      <Surface {...props} />
    </ReactFlowProvider>
  );
}
