package dev.flowlab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.flowlab.api.Contract;
import dev.flowlab.runs.TraceAnalysis;
import dev.flowlab.simulation.Engine;
import dev.flowlab.workflow.Validation;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ReliabilityTest {
    final Validation validation=new Validation(new Contract());
    ReliabilityTest() throws Exception {}
    ObjectNode fixture(String name) throws Exception {
        try(var in=getClass().getResourceAsStream("/contracts/fixtures/"+name+"/workflow.json")) {
            return (ObjectNode)Contract.JSON.readTree(in);
        }
    }
    ObjectNode config(ObjectNode doc,String id) {
        return (ObjectNode)doc.path("nodes").valueStream().filter(n->n.path("id").asText().equals(id))
                .findFirst().orElseThrow().get("config");
    }
    Engine.Result run(ObjectNode doc,String force) {
        var checked=validation.check(doc);
        assertTrue(checked.report().runnable(),checked.report().toString());
        var run=Engine.execute(checked.graph(),Contract.object("{}"),force);
        assertEquals(run.virtualDurationMs(),TraceAnalysis.from(run.trace()).criticalDurationMs());
        return run;
    }
    List<JsonNode> events(Engine.Result run,String type,String phase) {
        return run.trace().valueStream().filter(e->e.path("type").asText().equals(type) && e.path("phase").asText().equals(phase)).toList();
    }
    @Test void transientFailureThenSuccess() throws Exception {
        var run=run(fixture("retry-payment"),null);
        assertEquals("succeeded",run.status());
        assertEquals(80,run.virtualDurationMs());
        assertEquals(2,events(run,"node_entered","attempt").size());
        assertTrue(events(run,"node_failed","attempt").getFirst().get("willRetry").asBoolean());
        assertEquals(20,events(run,"node_completed","backoff").getFirst().get("durationMs").asLong());
        assertTrue(events(run,"node_completed","attempt").getFirst().at("/output/authorized").asBoolean());
    }
    @Test void completionWinsAtDeadlineAndLateWorkCannotPublish() throws Exception {
        var doc=fixture("retry-payment");
        var action=config(doc,"authorize");
        action.put("durationMs",50);
        var policy=action.putObject("policy").put("timeoutMs",50);
        assertEquals("succeeded",run(doc,null).status());
        policy.put("timeoutMs",49);
        var late=run(doc,null);
        assertEquals(49,late.virtualDurationMs());
        assertEquals("ATTEMPT_TIMEOUT",events(late,"node_failed","attempt").getFirst().at("/error/code").asText());
        assertTrue(late.trace().valueStream().noneMatch(e->e.has("output") || e.path("nodeId").asText().equals("end")));
    }
    @Test void exponentialBackoffCapsAndExhausts() throws Exception {
        var doc=fixture("retry-payment");
        config(doc,"authorize").putObject("policy").put("maxAttempts",5).put("transientFailures",5)
                .put("backoffMode","exponential").put("backoffMs",5).put("backoffCapMs",12);
        var result=run(doc,null);
        assertEquals("failed",result.status());
        assertEquals(List.of(5,10,12,12),events(result,"node_completed","backoff").stream()
                .map(e->e.get("durationMs").asInt()).toList());
        assertEquals(189,result.virtualDurationMs());
    }
    @Test void reverseCompensationRetainsOriginalErrorAndContinues() throws Exception {
        var run=run(fixture("payment-reservation"),null);
        assertEquals("failed",run.status());
        assertEquals(162,run.virtualDurationMs());
        assertEquals(List.of("authorize","reserve"),events(run,"node_entered","compensation").stream()
                .map(e->e.get("nodeId").asText()).toList());
        var last=run.trace().get(run.trace().size()-1);
        assertEquals("failed",last.get("compensationOutcome").asText());
        assertEquals(events(run,"node_failed","attempt").getFirst().get("instanceId"),last.get("failureInstanceId"));
        assertEquals(1,events(run,"node_failed","compensation").size());
    }
    @Test void tiedFailureCancelsSiblingBeforeItCanPublishOrCompensate() throws Exception {
        var doc=fixture("payment-reservation");
        config(doc,"authorize").put("durationMs",80);
        var run=run(doc,"reserve");
        assertEquals(100,run.virtualDurationMs());
        assertEquals("authorize",events(run,"node_cancelled","attempt").getFirst().get("nodeId").asText());
        assertTrue(events(run,"node_entered","compensation").isEmpty());
        assertTrue(run.trace().valueStream().noneMatch(e->e.path("nodeId").asText().equals("ready")));
    }
    @Test void siblingFailureDuringBackoffSuppressesTheNextAttempt() throws Exception {
        var doc=fixture("payment-reservation");
        var payment=config(doc,"authorize");
        payment.put("durationMs",30);
        payment.putObject("policy").put("maxAttempts",2).put("transientFailures",1).put("backoffMs",100);
        var run=run(doc,"reserve");
        assertEquals("failed",run.status());
        var cancelled=events(run,"node_cancelled","backoff").getFirst();
        assertEquals(50,cancelled.get("durationMs").asInt());
        assertEquals("authorize",cancelled.get("nodeId").asText());
        assertEquals(1,events(run,"node_entered","attempt").stream()
                .filter(e->e.get("nodeId").asText().equals("authorize")).count());
        assertTrue(events(run,"node_entered","compensation").isEmpty());
    }
    @Test void equalTimeSuccessesCompensateInReverseSchedulerOrder() throws Exception {
        var doc=fixture("payment-reservation");
        config(doc,"authorize").put("durationMs",80);
        var run=run(doc,null);
        assertEquals(List.of("authorize","reserve"),events(run,"node_entered","compensation").stream()
                .map(e->e.get("nodeId").asText()).toList());
    }
    @Test void rejectsPolicyExpansionBeforeRunning() throws Exception {
        var doc=fixture("retry-payment");
        var nodes=doc.withArray("nodes");
        var edges=doc.withArray("edges");
        var action=((ObjectNode)nodes.get(1)).deepCopy();
        ((ObjectNode)action.at("/config/policy")).put("maxAttempts",5);
        for(int i=0;i<30;i++) {
            String id="extra"+i;
            nodes.add(action.deepCopy().put("id",id));
            ((ObjectNode)edges.get(edges.size()-1)).put("target",id);
            edges.addObject().put("id","edge"+i).put("source",id).put("sourcePort","next").put("target","end");
        }
        var checked=validation.check(doc);
        assertTrue(checked.structure().isEmpty());
        assertTrue(checked.report().issues().stream().anyMatch(i->i.code().equals("POLICY_BUDGET")));
    }
}
