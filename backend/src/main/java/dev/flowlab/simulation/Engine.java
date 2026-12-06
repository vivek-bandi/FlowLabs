package dev.flowlab.simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import dev.flowlab.workflow.Graph;
import java.util.HashMap;
import java.util.Map;

/** A fresh execution context owns all state for one validated graph. */
public final class Engine {
    private final ArrayNode trace = JsonNodeFactory.instance.arrayNode();
    private final Map<String, ObjectNode> outputs = new HashMap<>();
    private long clock;

    public static final class Limit extends RuntimeException {
        Limit(String message) { super(message); }
    }
    public record Result(String engineVersion, String status, long virtualDurationMs, ArrayNode trace) {}
    public static Result execute(Graph graph, ObjectNode input, String failActionId) {
        return switch (graph.schemaVersion()) {
            case 1 -> new Engine().walk(graph,input,failActionId);
            case 2, 3 -> new ParallelEngine(graph,input,failActionId).run();
            default -> throw new IllegalArgumentException("Unsupported graph format");
        };
    }

    public static Result experiment(Graph graph,ObjectNode input,String failAction,ScenarioSampler sampler) {
        if(graph.schemaVersion()!=3) throw new IllegalArgumentException("Experiments require graph format 3");
        return new ParallelEngine(graph,input,failAction,sampler).run();
    }

    private ObjectNode event(String type) {
        int sequence = trace.size();
        return trace.addObject().put("seq", sequence).put("atMs", clock).put("type", type);
    }

    private Result finish(String status) {
        event("run_finished").put("status", status);
        return new Result("1", status, clock, trace);
    }

    private Result walk(Graph graph, ObjectNode input, String failActionId) {
        var nodes = new HashMap<String, Graph.Node>();
        var outgoing = new HashMap<String, Map<String, Graph.Edge>>();
        graph.nodes().forEach(node -> nodes.put(node.id(), node));
        graph.edges().forEach(edge -> outgoing.computeIfAbsent(edge.source(), k -> new HashMap<>())
                .put(edge.sourcePort(), edge));
        var node = graph.nodes().stream().filter(n -> n.type().equals("start")).findFirst().orElseThrow();
        event("run_started");
        for (int visit = 0; visit < 100; visit++) {
            var config = node.config();
            event("node_entered").put("nodeId", node.id());
            long duration = config.path("durationMs").asLong(0);
            clock += duration;
            var result = event("node_completed").put("nodeId", node.id()).put("durationMs", duration);
            if (node.type().equals("end")) return finish("succeeded");
            String port=resolve(node,input,failActionId,outputs,result);
            if (port==null) return finish("failed");
            var edge = outgoing.get(node.id()).get(port);
            result.put("edgeId", edge.id());
            node = nodes.get(edge.target());
        }
        throw new IllegalStateException("Validated graph exceeded visit limit");
    }

    // Evaluates one completed node under both engine versions. A failure has no outgoing port.
    static String resolve(Graph.Node node,ObjectNode input,String failActionId,Map<String,ObjectNode> outputs,ObjectNode result) {
        var config=node.config();
        String port = "next";
        switch (node.type()) {
            case "start", "delay", "end", "fork", "join" -> { }
            case "action" -> {
                if (node.id().equals(failActionId))
                    return fail(result, "FORCED_ACTION_FAILURE", "Action failure forced for this run.");
                if (config.path("outcome").asText().equals("failed"))
                    return fail(result, "ACTION_FAILED", config.path("failureMessage").asText());
                return publish(node,outputs,result);
            }
            case "condition" -> {
                var evidence = config.deepCopy();
                var source = config.path("source");
                var fields = source.path("kind").asText().equals("input") ? input : outputs.get(source.path("nodeId").asText());
                result.set("condition", evidence);
                if (fields == null) return fail(result, "OUTPUT_UNAVAILABLE", "Source action has no output on this path.");
                var observed = fields.get(config.path("field").asText());
                if (observed == null) return fail(result, "FIELD_MISSING", "The selected field is missing.");
                evidence.set("observed", observed);
                var literal = config.get("literal");
                if (observed.getNodeType() != literal.getNodeType())
                    return fail(result, "TYPE_MISMATCH", "Observed value and literal have different types.");
                boolean matched = compare(observed, config.path("operator").asText(), literal);
                evidence.put("result", matched);
                result.remove("condition");
                result.set("decision", evidence);
                port = Boolean.toString(matched);
            }
            default -> throw new IllegalStateException("Unexpected validated node type");
        }
        return port;
    }

    static String publish(Graph.Node node,Map<String,ObjectNode> outputs,ObjectNode result) {
        ObjectNode output=(ObjectNode)node.config().get("output");
        if (output==null) output=JsonNodeFactory.instance.objectNode();
        outputs.put(node.id(),output);
        result.set("output",output);
        return "next";
    }

    private static String fail(ObjectNode result, String code, String message) {
        result.put("type", "node_failed").putObject("error").put("code", code).put("message", message);
        return null;
    }

    private static boolean compare(JsonNode observed, String operator, JsonNode literal) {
        int order = observed.isNumber() ? observed.decimalValue().compareTo(literal.decimalValue())
                : (observed.equals(literal) ? 0 : 1);
        return switch (operator) {
            case "eq" -> order == 0;
            case "ne" -> order != 0;
            case "lt" -> order < 0;
            case "lte" -> order <= 0;
            case "gt" -> order > 0;
            case "gte" -> order >= 0;
            default -> throw new IllegalStateException("Unexpected validated operator");
        };
    }
}
