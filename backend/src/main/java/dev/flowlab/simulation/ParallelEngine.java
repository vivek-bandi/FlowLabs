package dev.flowlab.simulation;

import com.fasterxml.jackson.databind.node.*;
import dev.flowlab.workflow.Graph;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Discrete-event simulation of validated parallel and reliability graphs. One instance per submission. */
final class ParallelEngine {
    static final long MAX_TIME = 7L * 86400000;
    static final int MAX_EVENTS = 202, MAX_BYTES = 2 * 1024 * 1024;
    private record Arrival(String port,String predecessor,long at) {}
    private record Visit(Graph.Node node,List<String> lane,List<String> predecessors,List<Arrival> arrivals,
                         String phase,int attempt) {
        Visit(Graph.Node node,List<String> lane,List<String> predecessors,List<Arrival> arrivals) {
            this(node,lane,predecessors,arrivals,node.type().equals("action")?"attempt":"forward",1);
        }
        Visit next(String phase,int attempt,String cause) {
            return new Visit(node,lane,List.of(cause),List.of(),phase,attempt);
        }
    }
    private record Instance(int number,Visit visit,long started,ObjectNode injection) {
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
    private final ScenarioSampler sampler;
    private final int version;
    private final Deque<Instance> compensable = new ArrayDeque<>();
    private String originalFailure, compensationOutcome = "unused";
    private final ObjectNode input;
    private final String failAction;
    private long now;
    private int nextId, traceBytes=2;

    ParallelEngine(Graph graph,ObjectNode input,String failAction) {
        this(graph,input,failAction,null);
    }
    ParallelEngine(Graph graph,ObjectNode input,String failAction,ScenarioSampler sampler) {
        this.sampler=sampler;
        version=graph.schemaVersion();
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
                var visit=instance.visit();
                if (visit.phase().equals("backoff")) {
                    enqueue(visit.next("attempt",visit.attempt(),instance.id()));
                    continue;
                }
                String port=resolve(instance,result);
                if (port==null) {
                    if (canRetry(visit,result)) {
                        result.put("willRetry",true);
                        enqueue(visit.next("backoff",visit.attempt()+1,instance.id()));
                        continue;
                    }
                    originalFailure=instance.id();
                    for (var pending:running.values()) {
                        var cancelled=terminal("node_cancelled",pending);
                        if (version==3) cancelled.put("reason","Terminal failure in "+originalFailure);
                    }
                    compensate();
                    return finish("failed");
                }
                if (version==3 && node.config().has("compensation")) compensable.push(instance);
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

    private String resolve(Instance instance,ObjectNode result) {
        var visit=instance.visit();
        var node=visit.node();
        if (version==3 && node.type().equals("action")) {
            var policy=node.config().path("policy");
            if (requestedDuration(instance)>policy.path("timeoutMs").asLong(Long.MAX_VALUE))
                return failure(result,"ATTEMPT_TIMEOUT","Action exceeded its virtual deadline.");
            var injection=instance.injection();
            if (!node.id().equals(failAction) && injection!=null && injection.has("outcome")) {
                if (injection.get("outcome").asText().equals("failed"))
                    return failure(result,"ACTION_FAILED","Scenario injected action failure.");
                return Engine.publish(node,outputs,result);
            }
            if (!node.id().equals(failAction) && visit.attempt()<=policy.path("transientFailures").asInt())
                return failure(result,"ACTION_FAILED","Configured transient action failure.");
        }
        return Engine.resolve(node,input,failAction,outputs,result);
    }

    private boolean canRetry(Visit visit,ObjectNode result) {
        String code=result.path("error").path("code").asText();
        return version==3 && (code.equals("ACTION_FAILED") || code.equals("ATTEMPT_TIMEOUT"))
                && visit.attempt()<visit.node().config().path("policy").path("maxAttempts").asInt(1);
    }

    private static String failure(ObjectNode result,String code,String message) {
        result.put("type","node_failed").putObject("error").put("code",code).put("message",message);
        return null;
    }

    private void compensate() {
        String previous=originalFailure;
        if (!compensable.isEmpty()) compensationOutcome="succeeded";
        while (!compensable.isEmpty()) {
            var action=compensable.pop();
            var config=action.visit().node().config().get("compensation");
            var visit=new Visit(action.visit().node(),action.visit().lane(),List.of(previous,action.id()),
                    List.of(),"compensation",action.visit().attempt());
            var instance=begin(visit);
            now+=config.get("durationMs").asLong();
            if (now>MAX_TIME) throw new Engine.Limit("Virtual duration exceeds seven days.");
            var result=terminal("node_completed",instance);
            if (config.get("outcome").asText().equals("failed")) {
                failure(result,"COMPENSATION_FAILED","Configured compensation failed.");
                compensationOutcome="failed";
            }
            previous=instance.id();
        }
    }

    private long requestedDuration(Instance instance) {
        return instance.injection()!=null && instance.injection().has("durationMs")
                ? instance.injection().get("durationMs").asLong() : instance.visit().node().config().path("durationMs").asLong();
    }
    private long duration(Instance instance) {
        var visit=instance.visit();
        var config=visit.node().config();
        long duration=requestedDuration(instance);
        if (version!=3) return duration;
        var policy=config.path("policy");
        if (!visit.phase().equals("backoff")) return Math.min(duration,policy.path("timeoutMs").asLong(Long.MAX_VALUE));
        long delay=policy.path("backoffMs").asLong();
        if (policy.path("backoffMode").asText().equals("exponential"))
            delay=Math.min(delay * (1L << (visit.attempt()-2)),policy.path("backoffCapMs").asLong(86400000));
        return delay;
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
    private Instance begin(Visit visit) {
        var injection=sampler!=null && visit.phase().equals("attempt") ? sampler.evidence(visit.node().id(),visit.lane(),visit.attempt()) : null;
        var instance=new Instance(++nextId,visit,now,injection);
        var entered=nodeEvent("node_entered",instance);
        if(injection!=null) entered.set("injection",injection);
        var predecessors=entered.putArray("predecessors");
        visit.predecessors().forEach(predecessors::add);
        if (!visit.arrivals().isEmpty()) {
            var arrivals=entered.putArray("arrivals");
            for (var a:visit.arrivals()) arrivals.addObject().put("branch",a.port())
                    .put("instanceId",a.predecessor()).put("atMs",a.at());
        }
        return instance;
    }
    private void enter(Visit visit) {
        var instance=begin(visit);
        running.put(instance.number(),instance);
        queue.add(new Task(now+duration(instance),visit,instance));
    }

    private Engine.Result finish(String status) {
        var finished=event("run_finished").put("status",status);
        if (status.equals("failed")) {
            if (version==3) finished.put("failureInstanceId",originalFailure).put("compensationOutcome",compensationOutcome);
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
        return new Engine.Result(String.valueOf(version),status,now,trace);
    }
    private ObjectNode terminal(String type,Instance instance) {
        return nodeEvent(type,instance).put("durationMs",now-instance.started());
    }
    private ObjectNode nodeEvent(String type,Instance instance) {
        var result=event(type).put("nodeId",instance.visit().node().id()).put("instanceId",instance.id());
        if (version==3) {
            result.put("phase",instance.visit().phase());
            if (instance.visit().node().type().equals("action")) result.put("attempt",instance.visit().attempt());
        }
        branch(result,instance.visit().lane());
        return result;
    }
    private static void branch(ObjectNode event,List<String> lane) {
        var array=event.putArray("branch");
        lane.forEach(array::add);
    }
    private ObjectNode event(String type) {
        int limit=version==3 ? 512 : MAX_EVENTS;
        if (trace.size()>=limit) throw new Engine.Limit("Trace exceeds "+limit+" events.");
        if (!trace.isEmpty()) countLastEvent();
        int seq=trace.size();
        return trace.addObject().put("type",type).put("atMs",now).put("seq",seq);
    }
    private void countLastEvent() {
        traceBytes+=trace.get(trace.size()-1).toString().getBytes(StandardCharsets.UTF_8).length+(trace.size()>1?1:0);
        if (traceBytes>MAX_BYTES) throw new Engine.Limit("Parallel trace exceeds two MiB.");
    }
}
