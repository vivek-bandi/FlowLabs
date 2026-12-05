package dev.flowlab.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import dev.flowlab.api.*;
import dev.flowlab.api.Problem.Issue;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
public class Validation {
    private final Contract contract;
    public Validation(Contract contract) { this.contract = contract; }
    public record Report(boolean runnable,List<Issue> issues) {}
    public record Checked(Graph graph, List<Issue> structure, Report report) {}

    public Checked check(JsonNode document) {
        return check(document,switch(document.path("schemaVersion").asInt()) { case 2 -> 2; case 3 -> 3; default -> 1; });
    }
    public Checked check(JsonNode document,int version) {
        Contract.limit(document,256 * 1024);
        var issues = new ArrayList<>(contract.issues(version,"Definition", document));
        if (!issues.isEmpty()) return checked(null,issues,issues);
        var graph = Contract.JSON.convertValue(document, Graph.class);
        var nodes = new HashMap<String,Graph.Node>();
        var edgeIds = new HashSet<String>();
        for (int i=0; i<graph.nodes().size(); i++) {
            var n = graph.nodes().get(i);
            String path = "/nodes/" + i;
            if (nodes.put(n.id(),n) != null) issues.add(new Issue("DUPLICATE_ID","Duplicate node ID.",path,n.id(),null));
            if (!Double.isFinite(n.position().x()) || !Double.isFinite(n.position().y()))
                issues.add(new Issue("INVALID_POSITION","Canvas coordinates must be finite.",path + "/position",n.id(),null));
            if (n.config().has("output")) Contract.limit(n.config().get("output"),16 * 1024);
        }
        for (int i=0; i<graph.edges().size(); i++) {
            var e = graph.edges().get(i);
            String path = "/edges/" + i;
            if (!edgeIds.add(e.id())) issues.add(new Issue("DUPLICATE_ID","Duplicate edge ID.",path,null,e.id()));
            if (!nodes.containsKey(e.target()) || !nodes.containsKey(e.source()))
                issues.add(new Issue("UNKNOWN_ENDPOINT","Both ends must reference existing nodes.",path,null,e.id()));
            else if (!Graph.ports(nodes.get(e.source())).contains(e.sourcePort()))
                issues.add(new Issue("INVALID_PORT","Source node has no such output.",path + "/sourcePort",null,e.id()));
        }
        if (!issues.isEmpty()) return checked(graph,issues,issues);
        var starts = graph.nodes().stream().filter(n -> n.type().equals("start")).toList();
        if (starts.size()!=1) issues.add(new Issue("START_COUNT","Add exactly one Start.","/nodes",null,null));
        if (graph.nodes().stream().noneMatch(n -> n.type().equals("end")))
            issues.add(new Issue("END_REQUIRED","Add at least one End.","/nodes",null,null));
        var successors = new HashMap<String,List<String>>();
        graph.edges().forEach(e -> successors.computeIfAbsent(e.source(), k -> new ArrayList<>()).add(e.target()));
        var reachable = new HashSet<String>();
        if (starts.size()==1) traverse(starts.getFirst().id(),successors,reachable,new HashSet<>());
        var visited = new HashSet<String>();
        var active = new HashSet<String>();
        for (var n : graph.nodes()) if (traverse(n.id(),successors,visited,active)) {
            issues.add(new Issue("CYCLE","Remove the cycle before running.","/edges",n.id(),null));
            break;
        }
        for (int i=0; i<graph.nodes().size(); i++) {
            var n = graph.nodes().get(i);
            String path = "/nodes/" + i;
            if (starts.size()==1 && !reachable.contains(n.id())) issues.add(new Issue("UNREACHABLE","Connect this node to a path from Start.",path,n.id(),null));
            if (n.type().equals("start") && graph.edges().stream().anyMatch(e -> e.target().equals(n.id())))
                issues.add(new Issue("START_INCOMING","Start cannot have incoming edges.",path,n.id(),null));
            for (var port : Graph.ports(n)) {
                long count = graph.edges().stream().filter(e -> e.source().equals(n.id()) && e.sourcePort().equals(port)).count();
                if (count!=1) issues.add(new Issue("PORT_COUNT","Connect " + port + " to exactly one node.",path,n.id(),null));
            }
            checkConfig(n,nodes,path + "/config",issues);
        }
        if (version==3) {
            int visits = 0;
            for (var node : graph.nodes()) {
                int attempts = node.config().path("policy").path("maxAttempts").asInt(1);
                visits += 2*attempts-1 + (node.config().has("compensation") ? 1 : 0);
            }
            if (2*visits+2>512) issues.add(new Issue("POLICY_BUDGET","Reduce attempts to stay within 512 events.","/nodes",null,null));
        }
        if (version>=2 && issues.isEmpty()) issues.addAll(Regions.check(graph,nodes,starts.getFirst()));
        return checked(graph,List.of(),issues);
    }

    private static boolean traverse(String id, Map<String,List<String>> edges, Set<String> visited, Set<String> active) {
        if (active.contains(id)) return true;
        if (!visited.add(id)) return false;
        active.add(id);
        boolean cyclic = false;
        for (var next : edges.getOrDefault(id,List.of())) cyclic |= traverse(next,edges,visited,active);
        active.remove(id);
        return cyclic;
    }

    private static void checkConfig(Graph.Node n, Map<String,Graph.Node> nodes,String path,List<Issue> issues) {
        var c = n.config();
        List<String> required = switch (n.type()) {
            case "action" -> c.path("outcome").asText().equals("failed") ? List.of("durationMs","outcome","failureMessage") : List.of("durationMs","outcome");
            case "delay" -> List.of("durationMs");
            case "fork" -> List.of("joinId","branches");
            case "condition" -> List.of("source","field","operator","literal");
            default -> List.of();
        };
        for (String key : required) if (!c.has(key))
            issues.add(new Issue("REQUIRED","Set " + key + ".",path + "/" + key,n.id(),null));
        if (c.path("source").path("kind").asText().equals("action")) {
            var source = nodes.get(c.path("source").path("nodeId").asText());
            if (source==null || !source.type().equals("action"))
                issues.add(new Issue("INVALID_SOURCE","Select an existing action.",path + "/source",n.id(),null));
        }
        if (c.has("operator") && !Set.of("eq","ne").contains(c.get("operator").asText()) && c.has("literal") && !c.get("literal").isNumber())
            issues.add(new Issue("INVALID_LITERAL","Ordering requires a numeric literal.",path + "/literal",n.id(),null));
    }

    private static Checked checked(Graph graph,List<Issue> structural,List<Issue> issues) {
        var ordered = issues.stream().sorted(Comparator.comparing(Issue::path).thenComparing(Issue::code)).toList();
        return new Checked(graph,List.copyOf(structural),new Report(ordered.isEmpty(),ordered));
    }
}
