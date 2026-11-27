package dev.flowlab.workflow;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

public record Graph(int schemaVersion, List<Node> nodes, List<Edge> edges) {
    public record Node(String id, String type, String label, Position position, ObjectNode config) {}
    public record Position(double x, double y) {}
    public record Edge(String id, String source, String sourcePort, String target) {}
    public static List<String> ports(Node node) {
        if (!node.type().equals("fork")) return ports(node.type());
        var branches = new java.util.ArrayList<String>();
        node.config().path("branches").forEach(branch -> branches.add(branch.asText()));
        return branches.stream().sorted().toList();
    }
    public static List<String> ports(String type) {
        return switch (type) {
            case "end" -> List.of();
            case "condition" -> List.of("true", "false");
            default -> List.of("next");
        };
    }
}
