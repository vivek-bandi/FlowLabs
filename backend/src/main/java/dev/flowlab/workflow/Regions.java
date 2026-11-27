package dev.flowlab.workflow;

import dev.flowlab.api.Problem.Issue;
import java.util.*;

/** Checks structured parallel regions after the ordinary DAG and port checks pass. */
final class Regions {
    private record Branch(String join,String port) {}
    private final Graph graph;
    private final Map<String,Graph.Node> nodes;
    private final Map<String,List<Graph.Edge>> outgoing = new HashMap<>();
    private final Map<String,List<Branch>> scopes = new HashMap<>();
    private final List<Issue> issues = new ArrayList<>();

    private Regions(Graph graph, Map<String,Graph.Node> nodes) {
        this.graph=graph;
        this.nodes=nodes;
        for (var edge:graph.edges()) outgoing.computeIfAbsent(edge.source(),k->new ArrayList<>()).add(edge);
    }

    static List<Issue> check(Graph graph, Map<String,Graph.Node> nodes, Graph.Node start) {
        var regions=new Regions(graph,nodes);
        var paired=new HashSet<String>();
        for (var node:graph.nodes()) if (node.type().equals("fork")) {
            var join=nodes.get(node.config().path("joinId").asText());
            if (join==null || !join.type().equals("join") || !paired.add(join.id()))
                regions.issue(node,"INVALID_JOIN","Choose a Join paired only with this Fork.","/config/joinId");
        }
        for (var node:graph.nodes()) if (node.type().equals("join") && !paired.contains(node.id()))
            regions.issue(node,"UNPAIRED_JOIN","Pair this Join with a Fork.","");
        if (regions.issues.isEmpty()) regions.visit(start,List.of());
        if (regions.issues.isEmpty()) regions.checkReads(start);
        return regions.issues;
    }

    private void visit(Graph.Node node,List<Branch> scope) {
        if (node.type().equals("join")) {
            if (scope.isEmpty() || !scope.getLast().join().equals(node.id())) {
                issue(node,"REGION_BOUNDARY","A branch reached a Join outside its paired region.","");
                return;
            }
            scope=scope.subList(0,scope.size()-1);
        }
        var prior=scopes.putIfAbsent(node.id(),scope);
        if (prior!=null) {
            if (!prior.equals(scope)) issue(node,"REGION_MERGE","Parallel branches must meet at their paired Join.","");
            return;
        }
        if (node.type().equals("end") && !scope.isEmpty())
            issue(node,"JOIN_BYPASS","This branch ends before its paired Join.","");
        for (var edge:outgoing.getOrDefault(node.id(),List.of())) {
            var next=scope;
            if (node.type().equals("fork")) {
                next=new ArrayList<>(scope);
                next.add(new Branch(node.config().get("joinId").asText(),edge.sourcePort()));
            }
            visit(nodes.get(edge.target()),next);
        }
    }

    private void checkReads(Graph.Node start) {
        for (var node:graph.nodes()) {
            var source=node.config().path("source");
            if (!source.path("kind").asText().equals("action")) continue;
            for (var region:scopes.get(source.get("nodeId").asText())) {
                if (!scopes.get(node.id()).contains(region) && reachesWithout(start.id(),node.id(),region.join(),new HashSet<>())) {
                    issue(node,"CROSS_BRANCH_READ","Read this branch output after its paired Join.","/config/source");
                    break;
                }
            }
        }
    }

    private boolean reachesWithout(String id,String target,String excluded,Set<String> visited) {
        if (id.equals(excluded) || !visited.add(id)) return false;
        if (id.equals(target)) return true;
        return outgoing.getOrDefault(id,List.of()).stream().anyMatch(e->reachesWithout(e.target(),target,excluded,visited));
    }

    private void issue(Graph.Node node,String code,String message,String suffix) {
        var issue=new Issue(code,message,"/nodes/"+graph.nodes().indexOf(node)+suffix,node.id(),null);
        if (!issues.contains(issue)) issues.add(issue);
    }
}
