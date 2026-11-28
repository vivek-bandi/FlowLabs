package dev.flowlab;

import com.fasterxml.jackson.databind.node.*;
import dev.flowlab.api.Contract;
import dev.flowlab.workflow.*;
import dev.flowlab.simulation.Engine;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ParallelTest {
    final ObjectNode doc=example();
    final Validation validation=new Validation(new Contract());
    ParallelTest() throws Exception {}
    static ObjectNode example() {
        try (var in=ParallelTest.class.getResourceAsStream("/contracts/fixtures/fulfillment/workflow.json")) {
            return (ObjectNode)Contract.JSON.readTree(in);
        } catch(Exception e) { throw new IllegalStateException(e); }
    }
    Graph ready() {
        var checked=validation.check(doc);
        assertTrue(checked.report().runnable(),checked.report().toString());
        return checked.graph();
    }
    Engine.Result run(String fail) { return Engine.execute(ready(),Contract.object("{}"),fail); }
    ObjectNode node(String id) {
        for (var n:doc.get("nodes")) if (n.get("id").asText().equals(id)) return (ObjectNode)n;
        throw new AssertionError(id);
    }
    @Test void overlappingWorkReleasesExactlyOnce() {
        var result=run(null);
        assertEquals(150,result.virtualDurationMs());
        var entries=new HashSet<String>();
        for (var e:result.trace()) if (e.path("type").asText().equals("node_entered")) {
            assertTrue(entries.add(e.path("instanceId").asText()));
            for (var parent:e.path("predecessors")) assertTrue(entries.contains(parent.asText()));
            if (e.path("nodeId").asText().equals("ready")) {
                assertEquals(140,e.path("atMs").asLong());
                assertEquals(100,e.at("/arrivals/0/atMs").asLong());
                assertEquals(140,e.at("/arrivals/1/atMs").asLong());
                assertEquals(2,e.path("predecessors").size());
            }
        }
        assertEquals(8,entries.size());
    }
    @Test void tiedCompletionsRepeatAcrossPermutations() {
        ((ObjectNode)node("reserve").get("config")).put("durationMs",120);
        var g=ready();
        var expected=Engine.execute(g,Contract.object("{}"),null).trace();
        var random=new Random(115);
        for (int i=0;i<100;i++) {
            var nodes=new ArrayList<>(g.nodes());
            var edges=new ArrayList<>(g.edges());
            Collections.shuffle(nodes,random);
            Collections.shuffle(edges,random);
            assertEquals(expected,Engine.execute(new Graph(2,nodes,edges),Contract.object("{}"),null).trace());
        }
    }
    @Test void firstFailureCancelsActiveSiblingsAndNeverReleasesJoin() {
        var result=run("reserve");
        assertEquals("failed",result.status());
        assertEquals(100,result.virtualDurationMs());
        var events=result.trace();
        var cancelled=events.get(events.size()-2);
        assertEquals("node_cancelled",cancelled.path("type").asText());
        assertEquals("authorize",cancelled.path("nodeId").asText());
        assertEquals(80,cancelled.path("durationMs").asInt());
        for (var event:events) assertNotEquals("ready",event.path("nodeId").asText());
    }
    @Test void reportsMalformedRegionsAndPrematureReads() {
        var fork=(ObjectNode)node("dispatch").get("config");
        fork.put("joinId","end");
        assertIssue("INVALID_JOIN","dispatch");
        fork.put("joinId","ready");
        var edge=(ObjectNode)doc.at("/edges/4");
        edge.put("target","end");
        assertIssue("JOIN_BYPASS","end");
        edge.put("target","ready");
        node("reserve").put("type","condition").set("config",Contract.object("""
            {"source":{"kind":"action","nodeId":"authorize"},"field":"ok","operator":"eq","literal":true}
            """));
        edge.put("sourcePort","true");
        doc.withArray("edges").add(edge.deepCopy().put("sourcePort","false").put("id","otherwise"));
        assertIssue("CROSS_BRANCH_READ","reserve");
        fork.withArray("branches").removeAll();
        assertFalse(validation.check(doc).structure().isEmpty());
        for (int i=0;i<9;i++) fork.withArray("branches").add("b"+i);
        assertFalse(validation.check(doc).structure().isEmpty());
    }
    void assertIssue(String code,String nodeId) {
        var checked=validation.check(doc);
        assertTrue(checked.structure().isEmpty());
        assertTrue(checked.report().issues().stream().anyMatch(i->i.code().equals(code)&&nodeId.equals(i.nodeId())),checked.report().toString());
    }

    @Test void nestedForksAndEightDirectBranchesCollapseOnlyAtTheirOwnJoins() {
        var inner=node("reserve");
        inner.put("type","fork");
        var fork=inner.putObject("config").put("joinId","inventory-ready");
        var branches=fork.putArray("branches");
        var join=node("ready").deepCopy().put("id","inventory-ready");
        doc.withArray("nodes").add(join);
        ((ObjectNode)doc.at("/edges/4")).put("source","inventory-ready");
        for (int i=0;i<8;i++) {
            String branch="stock"+i;
            branches.add(branch);
            doc.withArray("edges").addObject().put("id",branch).put("source","reserve")
                    .put("sourcePort",branch).put("target","inventory-ready");
        }
        var result=run(null);
        assertEquals(150,result.virtualDurationMs());
        var innerEntry=result.trace().valueStream().filter(e->e.path("nodeId").asText().equals("inventory-ready")
                && e.has("arrivals")).findFirst().orElseThrow();
        assertEquals(8,innerEntry.get("arrivals").size());
        assertEquals(1,innerEntry.get("predecessors").size());
        assertEquals("inventory",innerEntry.at("/branch/0").asText());
        assertEquals(20,innerEntry.get("atMs").asLong());
    }

    @Test void zeroTimeFailureRecordsAQueuedBranchWithoutPublishingItsOutput() {
        ((ObjectNode)node("reserve").get("config")).put("durationMs",0);
        var result=run("reserve");
        assertEquals(20,result.virtualDurationMs());
        var last=result.trace().get(result.trace().size()-1);
        assertEquals("authorize",last.at("/pendingEntries/0/nodeId").asText());
        assertTrue(result.trace().valueStream().noneMatch(e->e.path("nodeId").asText().equals("authorize")));
    }

    // Exercise the engine guards directly, including invocations beyond the public graph-size limit.
    private Graph line(int count,long duration,String labelPrefix) {
        var nodes=new ArrayList<Graph.Node>();
        var edges=new ArrayList<Graph.Edge>();
        for (int i=0;i<count;i++) {
            String id=labelPrefix+i;
            var config=Contract.object("{}");
            String type=i==0?"start":i==count-1?"end":"delay";
            if (type.equals("delay")) config.put("durationMs",duration);
            nodes.add(new Graph.Node(id,type,id,new Graph.Position(i,0),config));
            if (i>0) edges.add(new Graph.Edge("e"+i,nodes.get(i-1).id(),"next",id));
        }
        return new Graph(2,nodes,edges);
    }
    @Test void eventTimeAndEncodedSizeBudgetsAreEnforced() {
        var input=Contract.object("{}");
        assertEquals(202,Engine.execute(line(100,0,"n"),input,null).trace().size());
        assertThrows(Engine.Limit.class,()->Engine.execute(line(101,0,"n"),input,null));
        assertEquals(604800000,Engine.execute(line(9,86400000,"n"),input,null).virtualDurationMs());
        assertThrows(Engine.Limit.class,()->Engine.execute(line(10,86400000,"n"),input,null));
        assertThrows(Engine.Limit.class,()->Engine.execute(line(100,0,"x".repeat(12000)),input,null));
    }
}
