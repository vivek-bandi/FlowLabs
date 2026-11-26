package dev.flowlab;

import dev.flowlab.api.Contract;
import dev.flowlab.workflow.Validation;
import dev.flowlab.simulation.Engine;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class GraphTest {
    final Validation validation = new Validation(new Contract());
    GraphTest() throws Exception {}
    ObjectNode payment() throws Exception {
        try(var stream=getClass().getResourceAsStream("/contracts/fixtures/payment/workflow.json")){
            return (ObjectNode)Contract.JSON.readTree(stream).get("definition");
        }
    }
    @Test void distinguishesDanglingEdgeFromIncompleteDraft() throws Exception {
        var graph=payment();
        var edges=(ArrayNode)graph.get("edges");
        edges.remove(0);
        var draft=validation.check(graph);
        assertTrue(draft.structure().isEmpty());
        assertFalse(draft.report().runnable());
        ((ObjectNode)edges.get(0)).put("target","absent");
        assertFalse(validation.check(graph).structure().isEmpty());
    }
    @Test void reportsCycleAndMissingFieldEvidence() throws Exception {
        var graph=payment();
        var condition=(ObjectNode)graph.at("/nodes/2/config");
        condition.put("field","missing");
        var checked=validation.check(graph);
        var result=Engine.execute(checked.graph(),Contract.JSON.createObjectNode(),null);
        assertEquals("FIELD_MISSING",result.trace().at("/6/error/code").asText());
        ((ObjectNode)graph.at("/edges/2")).put("target","authorize");
        assertTrue(validation.check(graph).report().issues().stream().anyMatch(i->i.code().equals("CYCLE")));
    }
    @ParameterizedTest
    @CsvSource({"order-processing,no,3600050","notification-delivery,yes,50","user-registration,no,50","document-approval,yes,50"})
    void exampleHasExpectedPath(String example,String end,long time) throws Exception {
        try(var stream=getClass().getResourceAsStream("/examples/"+example+".json")){
            var checked=validation.check(Contract.JSON.readTree(stream));
            assertTrue(checked.report().runnable());
            var result=Engine.execute(checked.graph(),Contract.JSON.createObjectNode(),null);
            assertEquals("succeeded",result.status());
            assertEquals(time,result.virtualDurationMs());
            assertEquals(end,result.trace().get(result.trace().size()-2).path("nodeId").asText());
        }
    }
}
