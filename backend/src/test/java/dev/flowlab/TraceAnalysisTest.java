package dev.flowlab;

import dev.flowlab.api.Contract;
import dev.flowlab.runs.TraceAnalysis;
import dev.flowlab.simulation.Engine;
import dev.flowlab.workflow.Graph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class TraceAnalysisTest {
    private TraceAnalysis analyze(int inventory,int payment,String fail) {
        var graph=Contract.JSON.convertValue(ParallelTest.example(),Graph.class);
        for(var node:graph.nodes()) {
            if(node.id().equals("reserve")) node.config().put("durationMs",inventory);
            if(node.id().equals("authorize")) node.config().put("durationMs",payment);
        }
        var result=Engine.execute(graph,Contract.object("{}"),fail);
        var original=result.trace().deepCopy();
        var analysis=TraceAnalysis.from(result.trace());
        assertEquals(original,result.trace());
        assertEquals(result.virtualDurationMs(),analysis.criticalDurationMs());
        return analysis;
    }

    @ParameterizedTest
    @CsvSource({"80,120,150,40","60,120,150,60","80,100,130,20","80,80,110,0","120,80,150,-40"})
    void criticalBranchesAndSlack(int inventory,int payment,int total,int difference) {
        var analysis=analyze(inventory,payment,null);
        assertEquals(total,analysis.criticalDurationMs());
        for(var interval:analysis.intervals()) {
            boolean critical=switch(interval.nodeId()) {
                case "reserve" -> inventory>=payment;
                case "authorize" -> payment>=inventory;
                default -> true;
            };
            assertEquals(critical,interval.critical(),interval.nodeId());
            if(interval.nodeId().equals("ready")) {
                assertEquals(2,interval.arrivals().size());
                assertEquals(new TraceAnalysis.Arrival("inventory",20+inventory,Math.max(0,difference)),interval.arrivals().getFirst());
                assertEquals(new TraceAnalysis.Arrival("payment",20+payment,Math.max(0,-difference)),interval.arrivals().getLast());
            }
        }
    }

    @Test void referenceAnalysisMatchesThePublishedContractAndTimingFixture() throws Exception {
        var analysis=analyze(80,120,null);
        var expected=Contract.JSON.readTree(java.nio.file.Path.of("../docs/fixtures/fulfillment/expected.json").toFile());
        assertEquals(expected.get("durationMs").asLong(),analysis.criticalDurationMs());
        var critical=analysis.intervals().stream().filter(TraceAnalysis.Interval::critical)
                .map(TraceAnalysis.Interval::nodeId).toList();
        assertEquals(expected.get("critical"),Contract.JSON.valueToTree(critical));
        try(var in=getClass().getResourceAsStream("/contracts/openapi-v2.json")) {
            var spec=Contract.JSON.readTree(in);
            var root=Contract.JSON.createObjectNode();
            root.set("components",spec.get("components"));
            root.set("$ref",spec.at("/paths/~1runs~1{id}~1analysis/get/responses/200/content/application~1json/schema/$ref"));
            var schema=com.networknt.schema.JsonSchemaFactory.getInstance(com.networknt.schema.SpecVersion.VersionFlag.V202012)
                    .getSchema(root);
            assertEquals(java.util.Set.of(),schema.validate(Contract.JSON.valueToTree(analysis)));
        }
    }

    @Test void failureExplainsOnlyItsCausalAncestors() {
        var analysis=analyze(80,120,"reserve");
        assertEquals(100,analysis.criticalDurationMs());
        assertTrue(analysis.intervals().stream().noneMatch(i->i.nodeId().equals("ready")));
        var payment=analysis.intervals().stream().filter(i->i.nodeId().equals("authorize")).findFirst().orElseThrow();
        assertEquals("cancelled",payment.outcome());
        assertFalse(payment.critical());
        assertEquals(80,payment.endMs()-payment.startMs());
    }
}
