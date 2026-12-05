package dev.flowlab.runs;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

/** Analysis version 1 over immutable causal events, in causal order. */
public record TraceAnalysis(int analysisVersion, long criticalDurationMs, List<Interval> intervals) {
    public record Arrival(String branch, long atMs, long slackMs) {}
    public record Interval(String instanceId, String nodeId, List<String> branch, long startMs,
                           long endMs, int endSequence, String outcome, boolean critical, List<Arrival> arrivals) {}

    public static TraceAnalysis from(JsonNode trace) {
        var entries = new LinkedHashMap<String,JsonNode>();
        var finishes = new HashMap<String,JsonNode>();
        var lengths = new HashMap<String,Long>();
        var longestParents = new HashMap<String,List<String>>();
        String terminal = null;
        for (var event : trace) {
            String id = event.path("instanceId").asText();
            String type = event.path("type").asText();
            switch (type) {
                case "node_entered" -> entries.put(id,event);
                case "node_completed", "node_failed", "node_cancelled" -> {
                    var entry = entries.get(id);
                    var parents = entry.get("predecessors").valueStream().map(JsonNode::asText).toList();
                    long prefix = parents.stream().mapToLong(lengths::get).max().orElse(0);
                    longestParents.put(id,parents.stream().filter(p -> lengths.get(p) == prefix).toList());
                    lengths.put(id,prefix + event.get("durationMs").asLong());
                    finishes.put(id,event);
                    // A recovery interval can follow the original failure. Cancelled siblings are never terminal causes.
                    if (!type.equals("node_cancelled")) terminal = id;
                }
                default -> { }
            }
        }

        var critical = new HashSet<String>();
        var pending = new ArrayDeque<String>();
        pending.add(Objects.requireNonNull(terminal));
        while (!pending.isEmpty()) {
            String id = pending.removeFirst();
            if (critical.add(id)) pending.addAll(longestParents.get(id));
        }

        var intervals = new ArrayList<Interval>();
        entries.forEach((id,entry) -> {
            var finish = finishes.get(id);
            long start = entry.get("atMs").asLong();
            var arrivals = entry.path("arrivals").valueStream().map(a -> {
                long at = a.get("atMs").asLong();
                return new Arrival(a.get("branch").asText(),at,start-at);
            }).toList();
            intervals.add(new Interval(id,entry.get("nodeId").asText(),
                    entry.get("branch").valueStream().map(JsonNode::asText).toList(),start,
                    finish.get("atMs").asLong(),finish.get("seq").asInt(),
                    finish.get("type").asText().substring("node_".length()),critical.contains(id),arrivals));
        });
        return new TraceAnalysis(1,lengths.get(terminal),List.copyOf(intervals));
    }
}
