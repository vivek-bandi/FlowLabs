package dev.flowlab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.flowlab.simulation.Engine;
import dev.flowlab.workflow.Graph;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class EngineTest {
    final ObjectMapper json = new ObjectMapper();
    JsonNode fixture(String name) throws Exception {
        return json.readTree(Path.of("../docs/fixtures/payment", name + ".json").toFile());
    }

    @ParameterizedTest
    @ValueSource(strings = {"approval","decline","forced-failure"})
    void matchesEveryRecordedEvent(String name) throws Exception {
        var scenario = fixture(name);
        var request = scenario.path("request");
        var graph = json.treeToValue(fixture("workflow").get("definition"), Graph.class);
        if (scenario.has("savedEdit")) {
            var edit = scenario.get("savedEdit");
            graph.nodes().stream().filter(n -> n.id().equals(edit.path("nodeId").asText())).findFirst()
                    .orElseThrow().config().set("output", edit.get("output"));
        }
        var result = Engine.execute(graph, (ObjectNode) request.get("input"), request.path("failActionId").asText(null));
        assertEquals(fixture(name + ".trace"), json.readTree(json.writeValueAsBytes(result)));
    }
}
