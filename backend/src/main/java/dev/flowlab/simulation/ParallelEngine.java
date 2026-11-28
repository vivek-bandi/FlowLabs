package dev.flowlab.simulation;

import com.fasterxml.jackson.databind.node.*;
import dev.flowlab.workflow.Graph;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Discrete-event simulation of a validated format 2 graph. One instance per submission. */
final class ParallelEngine {
    static final long MAX_TIME = 7L * 86400000;
    static final int MAX_EVENTS = 202, MAX_BYTES = 2 * 1024 * 1024;
    private record Arrival(String port,String predecessor,long at) {}
    private record Visit(Graph.Node node,List<String> lane,List<String> predecessors,List<Arrival> arrivals) {}
    private record Instance(int number,Visit visit,long started) {
        String id() { return "i"+number; }
    }
    private record Task(long at,Visit visit,Instance completion) {}
    private final PriorityQueue<Task> queue = new PriorityQueue<>(Comparator.comparingLong(Task::at)
            .thenComparing(t -> t.completion()==null).thenComparing(t -> t.visit().lane(),ParallelEngine::compareLanes)
            .thenComparing(t -> t.visit().node().id()));
    private final Map<String,Graph.Node> nodes = new HashMap<>();
    private final Map<String,Map<String,Graph.Edge>> outgoing = new HashMap<>();
    private final Map<String,Integer> joinSizes = new HashMap<>();
    private final Map<String,SortedMap<String,Arrival>> waiting = new HashMap<>();
    private final Map<Integer,Instance> running = new TreeMap<>();
    private final Map<String,ObjectNode> outputs = new HashMap<>();
    private final ArrayNode trace = JsonNodeFactory.instance.arrayNode();
    private final ObjectNode input;
    private final String failAction;
    private long now;
    private int nextId, traceBytes=2;

    ParallelEngine(Graph graph,ObjectNode input,String failAction) {
        this.input=input;
        this.failAction=failAction;
        for (var node:graph.nodes()) {
            nodes.put(node.id(),node);
            if (node.type().equals("fork")) joinSizes.put(node.config().get("joinId").asText(),Graph.ports(node).size());
        }
        for (var edge:graph.edges()) outgoing.computeIfAbsent(edge.source(),k->new TreeMap<>()).put(edge.sourcePort(),edge);
    }

    private static int compareLanes(List<String> left,List<String> right) {
        for (int i=0;i<Math.min(left.size(),right.size());i++) {
            int order=left.get(i).compareTo(right.get(i));
            if (order!=0) return order;
        }
        return Integer.compare(left.size(),right.size());
    }

    Engine.Result run() {
        event("run_started");
        var start=nodes.values().stream().filter(n->n.type().equals("start")).findFirst().orElseThrow();
        enqueue(new Visit(start,List.of(),List.of(),List.of()));
        while (!queue.isEmpty()) {
            var task=queue.remove();
            now=task.at();
            if (now>MAX_TIME) throw new Engine.Limit("Virtual duration exceeds seven days.");
            if (task.completion()==null) enter(task.visit());
            else {
                var instance=task.completion();
                running.remove(instance.number());
                var node=instance.visit().node();
                var result=terminal("node_completed",instance);
                String port=Engine.resolve(node,input,failAction,outputs,result);
                if (port==null) {
                    for (var pending:running.values()) terminal("node_cancelled",pending);
                    return finish("failed");
                }
                if (node.type().equals("end")) return finish("succeeded");
                if (node.type().equals("fork")) {
                    var edges=result.putArray("edgeIds");
                    for (var edge:outgoing.get(node.id()).values()) {
                        edges.add(edge.id());
                        var lane=new ArrayList<>(instance.visit().lane());
                        lane.add(edge.sourcePort());
                        advance(edge,lane,instance.id());
                    }
                } else {
                    var edge=outgoing.get(node.id()).get(port);
                    result.put("edgeId",edge.id());
                    advance(edge,instance.visit().lane(),instance.id());
                }
            }
        }
        throw new IllegalStateException("Validated parallel graph did not reach a terminal node");
    }

    private void enqueue(Visit visit) { queue.add(new Task(now,visit,null)); }

    private void advance(Graph.Edge edge,List<String> lane,String predecessor) {
        var target=nodes.get(edge.target());
        if (!target.type().equals("join")) {
            enqueue(new Visit(target,lane,List.of(predecessor),List.of()));
            return;
        }
        String branch=lane.getLast();
        var arrivals=waiting.computeIfAbsent(target.id(),k->new TreeMap<>());
        arrivals.put(branch,new Arrival(branch,predecessor,now));
        if (arrivals.size()==joinSizes.get(target.id())) {
            var causes=arrivals.values().stream().map(Arrival::predecessor).distinct().toList();
            enqueue(new Visit(target,lane.subList(0,lane.size()-1),causes,List.copyOf(arrivals.values())));
            waiting.remove(target.id());
        }
    }
    private void enter(Visit visit) {
        var instance=new Instance(++nextId,visit,now);
        var entered=nodeEvent("node_entered",instance);
        var predecessors=entered.putArray("predecessors");
        visit.predecessors().forEach(predecessors::add);
        if (!visit.arrivals().isEmpty()) {
            var arrivals=entered.putArray("arrivals");
            for (var a:visit.arrivals()) arrivals.addObject().put("branch",a.port())
                    .put("instanceId",a.predecessor()).put("atMs",a.at());
        }
        running.put(instance.number(),instance);
        queue.add(new Task(now+visit.node().config().path("durationMs").asLong(),visit,instance));
    }

    private Engine.Result finish(String status) {
        var finished=event("run_finished").put("status",status);
        if (status.equals("failed")) {
            var pending=queue.stream().filter(t->t.completion()==null).sorted(queue.comparator()).toList();
            if (!pending.isEmpty()) {
                var skipped=finished.putArray("pendingEntries");
                for (var task:pending) {
                    var item=skipped.addObject().put("nodeId",task.visit().node().id());
                    branch(item,task.visit().lane());
                }
            }
        }
        countLastEvent();
        return new Engine.Result("2",status,now,trace);
    }
    private ObjectNode terminal(String type,Instance instance) {
        return nodeEvent(type,instance).put("durationMs",now-instance.started());
    }
    private ObjectNode nodeEvent(String type,Instance instance) {
        var result=event(type).put("nodeId",instance.visit().node().id()).put("instanceId",instance.id());
        branch(result,instance.visit().lane());
        return result;
    }
    private static void branch(ObjectNode event,List<String> lane) {
        var array=event.putArray("branch");
        lane.forEach(array::add);
    }
    private ObjectNode event(String type) {
        if (trace.size()>=MAX_EVENTS) throw new Engine.Limit("Parallel trace exceeds 202 events.");
        if (!trace.isEmpty()) countLastEvent();
        int seq=trace.size();
        return trace.addObject().put("type",type).put("atMs",now).put("seq",seq);
    }
    private void countLastEvent() {
        traceBytes+=trace.get(trace.size()-1).toString().getBytes(StandardCharsets.UTF_8).length+(trace.size()>1?1:0);
        if (traceBytes>MAX_BYTES) throw new Engine.Limit("Parallel trace exceeds two MiB.");
    }
}
