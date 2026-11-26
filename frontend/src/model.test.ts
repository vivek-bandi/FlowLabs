import { describe, expect, it } from "vitest";
import { connectionIssue, newNode, parseFields, type Graph } from "./model";
describe("editor graph rules", () => {
  const nodes = (["start", "action", "end"] as const).map((k, i) => ({
    ...newNode(k, { x: i * 200, y: 0 }),
    id: k,
  }));
  const graph: Graph = {
    schemaVersion: 1,
    nodes,
    edges: [
      { id: "edge", source: "start", sourcePort: "next", target: "action" },
    ],
  };
  it("allows a connection to End", () =>
    expect(connectionIssue(graph, "action", "next", "end")).toBeNull());
  it("explains occupied ports and cycles", () => {
    expect(connectionIssue(graph, "start", "next", "end")).toMatch(
      /Disconnect/,
    );
    expect(connectionIssue(graph, "action", "next", "action")).toMatch(/cycle/);
  });
  it("bounds input to flat safe values", () => {
    expect(parseFields('{"approved":false}')).toEqual({ approved: false });
    expect(() => parseFields('{"price":1.5}')).toThrow();
  });
});
