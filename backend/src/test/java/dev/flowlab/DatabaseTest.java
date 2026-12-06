package dev.flowlab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.flowlab.api.Contract;
import org.junit.jupiter.api.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import java.net.URI;
import java.net.http.*;
import java.sql.DriverManager;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
class DatabaseTest {
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine")
            .withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));
    static final String appPassword = UUID.randomUUID().toString();
    static final UUID legacyWorkflow=UUID.randomUUID(), legacyRun=UUID.randomUUID();
    static final UUID parallelHistory=UUID.randomUUID();
    static JsonNode parallelTrace;
    private static JsonNode paymentFixture(String name) throws Exception {
        return Contract.JSON.readTree(java.nio.file.Path.of("../docs/fixtures/payment",name+".json").toFile());
    }
    @DynamicPropertySource static void database(DynamicPropertyRegistry props) throws Exception {
        postgres.start();
        try (var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
             var sql=connection.createStatement()) {
            sql.execute("create role flowlab_app login password '" + appPassword + "'");
        }
        // Bootstrap an installed v1 database before Spring applies the new migration.
        org.flywaydb.core.Flyway.configure().dataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword())
                .target("1").load().migrate();
        try (var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
             var workflow=connection.prepareStatement("""
                insert into workflows(id,name,definition) values(?,'Legacy',jsonb_set(?::jsonb,'{schemaVersion}','1.0'))
                """);
             var run=connection.prepareStatement("""
                insert into simulation_runs(id,workflow_id,workflow_revision,workflow_name,definition_snapshot,
                engine_version,input,status,virtual_duration_ms,trace)
                select ?,id,revision,name,definition,'1','{}','succeeded',120,?::jsonb from workflows where id=?
                """)) {
            workflow.setObject(1,legacyWorkflow);
            workflow.setString(2,paymentFixture("workflow").get("definition").toString());
            workflow.executeUpdate();
            run.setObject(1,legacyRun);
            run.setString(2,paymentFixture("approval.trace").get("trace").toString());
            run.setObject(3,legacyWorkflow);
            run.executeUpdate();
        }
        org.flywaydb.core.Flyway.configure().dataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword())
                .target("2").load().migrate();
        var definition=ParallelTest.example();
        var graph=Contract.JSON.convertValue(definition,dev.flowlab.workflow.Graph.class);
        parallelTrace=dev.flowlab.simulation.Engine.execute(graph,Contract.object("{}"),null).trace();
        try (var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
             var sql=connection.prepareStatement("""
                insert into simulation_runs(id,workflow_id,workflow_revision,workflow_name,definition_snapshot,
                engine_version,trace_format_version,input,status,virtual_duration_ms,trace)
                values(?,?,1,'Prior parallel run',?::jsonb,'2',2,'{}','succeeded',150,?::jsonb)
                """)) {
            sql.setObject(1,parallelHistory);
            sql.setObject(2,UUID.randomUUID());
            sql.setString(3,definition.toString());
            sql.setString(4,parallelTrace.toString());
            sql.executeUpdate();
        }
        props.add("spring.datasource.url",postgres::getJdbcUrl);
        props.add("spring.datasource.password",() -> appPassword);
        props.add("spring.flyway.url",postgres::getJdbcUrl);
        props.add("spring.flyway.user",postgres::getUsername);
        props.add("spring.flyway.password",postgres::getPassword);
    }
    @AfterAll static void stop() { postgres.stop(); }
    @LocalServerPort int port;
    final HttpClient client = HttpClient.newHttpClient();
    record Reply(int status,JsonNode data) {}
    Reply api(String method,String path,JsonNode body) throws Exception {
        return api(1,method,path,body);
    }
    Reply api(int version,String method,String path,JsonNode body) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/v"+version+path))
                .header("Content-Type","application/json");
        var reply=client.send(builder.method(method,body==null ? HttpRequest.BodyPublishers.noBody() :
                HttpRequest.BodyPublishers.ofString(body.toString())).build(),HttpResponse.BodyHandlers.ofString());
        return new Reply(reply.statusCode(),Contract.JSON.readTree(reply.body()));
    }
    ObjectNode payment() throws Exception {
        var r=api("POST","/workflows",Contract.object("{\"name\":\"Payment\",\"exampleId\":\"payment-processing\"}"));
        assertEquals(201,r.status,r.toString());
        return (ObjectNode)r.data;
    }
    ObjectNode request() {
        var doc=Contract.JSON.createObjectNode().put("runId",UUID.randomUUID().toString()).put("expectedRevision",1);
        doc.putObject("input");
        return doc;
    }
    @Test void duplicateRequestsSerializeAndRetainTheirOriginalSnapshot() throws Exception {
        var workflow=payment();
        String path="/workflows/"+workflow.path("id").asText();
        var request=request();
        List<Reply> replies=race(() -> api("POST",path+"/runs",request),() -> api("POST",path+"/runs",request));
        assertEquals(List.of(200,201),replies.stream().map(Reply::status).sorted().toList(),replies.toString());
        var original=replies.getFirst().data;
        assertEquals(original,replies.getLast().data);
        var edit=Contract.JSON.createObjectNode().put("expectedRevision",1).put("name","Edited");
        edit.set("definition",workflow.get("definition"));
        var edits=race(() -> api("PUT",path,edit),() -> api("PUT",path,edit));
        assertEquals(List.of(200,409),edits.stream().map(Reply::status).sorted().toList());
        assertEquals("STALE_REVISION",api("POST",path+"/runs",request()).data.path("code").asText());
        assertEquals(original,api("POST",path+"/runs",request).data);
        assertEquals(409,api("DELETE",path+"?expectedRevision=1",null).status);
        assertEquals(204,api("DELETE",path+"?expectedRevision=2",null).status);
        assertEquals(original,api("GET","/runs/"+request.path("runId").asText(),null).data);
        assertEquals(original,api("POST",path+"/runs",request).data);
        assertEquals("RUN_ID_CONFLICT",api("POST",path+"/runs",request.deepCopy().put("expectedRevision",2)).data.path("code").asText());
        assertEquals(404,api("POST",path+"/runs",request()).status);
        long historyCount=0;
        for (var row:api("GET","/runs",null).data) if (row.path("id").equals(request.path("runId"))) historyCount++;
        assertEquals(1,historyCount);
    }

    @Test void migrationPreservesOldRunsAndIntegralGraphVersionSpellings() throws Exception {
        String path="/workflows/"+legacyWorkflow;
        var old=api("GET",path,null);
        assertEquals(200,old.status);
        assertTrue(old.data.at("/validation/runnable").asBoolean());
        var original=api("GET","/runs/"+legacyRun,null);
        assertEquals(200,original.status);
        assertFalse(original.data.has("traceFormatVersion"));
        assertEquals(paymentFixture("approval.trace").get("trace"),original.data.get("trace"));
        assertEquals(204,api("DELETE",path+"?expectedRevision=1",null).status);
        assertEquals(original,api("GET","/runs/"+legacyRun,null));
        assertEquals(original,api("POST",path+"/runs",request().put("runId",legacyRun.toString())));
    }

    @Test void competingPayloadsHaveOneWinner() throws Exception {
        var path="/workflows/"+payment().path("id").asText()+"/runs";
        var first=request();
        var other=first.deepCopy().put("failActionId","authorize");
        var results=race(() -> api("POST",path,first),() -> api("POST",path,other));
        assertEquals(List.of(201,409),results.stream().map(Reply::status).sorted().toList(),results.toString());
        assertEquals("RUN_ID_CONFLICT",results.stream().filter(r -> r.status==409).findFirst().orElseThrow().data.path("code").asText());
    }
    @Test void parallelRunsRetryAcrossDeletionAndCannotCrossVersionBoundaries() throws Exception {
        var create=Contract.object("{\"name\":\"Order\",\"exampleId\":\"order-fulfillment\"}");
        var wf=api(2,"POST","/workflows",create);
        assertEquals(201,wf.status,wf.toString());
        String path="/workflows/"+wf.data.path("id").asText();
        assertTrue(wf.data.at("/validation/runnable").asBoolean());
        assertEquals(404,api("GET",path,null).status);
        assertEquals(404,api("DELETE",path+"?expectedRevision=1",null).status);
        assertFalse(api("POST","/validation",wf.data.path("definition")).data.path("runnable").asBoolean());
        var request=request();
        var replies=race(()->api(2,"POST",path+"/runs",request),()->api(2,"POST",path+"/runs",request));
        assertEquals(List.of(200,201),replies.stream().map(Reply::status).sorted().toList(),replies.toString());
        var run=replies.getFirst().data;
        assertEquals(150,run.path("virtualDurationMs").asInt());
        try (var contract=getClass().getResourceAsStream("/contracts/openapi-v2.json")) {
            var schema=Contract.object("{\"$ref\":\"#/components/schemas/Run\"}");
            schema.set("components",Contract.JSON.readTree(contract).get("components"));
            var validator=com.networknt.schema.JsonSchemaFactory.getInstance(com.networknt.schema.SpecVersion.VersionFlag.V202012)
                    .getSchema(schema);
            assertEquals(Set.of(),validator.validate(run));
        }
        assertEquals("2",run.path("engineVersion").asText());
        assertEquals(2,run.path("traceFormatVersion").asInt());
        assertEquals(409,api("POST",path+"/runs",request).status);
        var edit=Contract.object("{\"name\":\"Updated\",\"expectedRevision\":1}");
        edit.set("definition",wf.data.get("definition"));
        assertEquals(200,api(2,"PUT",path,edit).status);
        assertEquals(409,api(2,"POST",path+"/runs",request()).status);
        assertEquals(204,api(2,"DELETE",path+"?expectedRevision=2",null).status);
        assertEquals(run,api(2,"GET","/runs/"+run.path("id").asText(),null).data);
        assertEquals(run,api(2,"POST",path+"/runs",request).data);
        assertEquals(404,api("GET","/runs/"+run.path("id").asText(),null).status);
        assertEquals(replies.getLast().data,run);
    }

    @Test void formatThreeMigrationRetainsExistingParallelEvidence() throws Exception {
        String path="/runs/"+parallelHistory;
        var run=api(2,"GET",path,null);
        assertEquals(200,run.status);
        assertEquals(Contract.JSON.readTree(parallelTrace.toString()),run.data.get("trace"),"Recorded v2 events changed during migration");
        assertEquals(150,api(2,"GET",path+"/analysis",null).data.path("criticalDurationMs").asInt());
        assertEquals(404,api(3,"GET",path,null).status);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"retry-payment","payment-reservation"})
    void reliableRunConformsToContractAndSurvivesDeletion(String example) throws Exception {
        var create=Contract.JSON.createObjectNode().put("name",example).put("exampleId",example);
        var wf=api(3,"POST","/workflows",create);
        assertEquals(201,wf.status);
        String path="/workflows/"+wf.data.get("id").asText();
        var req=request();
        var replies=race(()->api(3,"POST",path+"/runs",req),()->api(3,"POST",path+"/runs",req));
        assertEquals(List.of(200,201),replies.stream().map(Reply::status).sorted().toList());
        var run=replies.getFirst().data;
        assertFormatThreeRun(run);
        assertEquals(204,api(3,"DELETE",path+"?expectedRevision=1",null).status);
        assertEquals(run,api(3,"POST",path+"/runs",req).data);
        assertEquals(409,api(2,"POST",path+"/runs",req).status);
        assertEquals(run.get("virtualDurationMs"),api(3,"GET","/runs/"+run.get("id").asText()+"/analysis",null).data.get("criticalDurationMs"));
    }

    private void assertFormatThreeRun(JsonNode run) throws Exception {
        try(var in=getClass().getResourceAsStream("/contracts/openapi-v3.json")){
            var schema=Contract.JSON.createObjectNode().put("$ref","#/components/schemas/Run");
            schema.set("components",Contract.JSON.readTree(in).get("components"));
            var validator=com.networknt.schema.JsonSchemaFactory.getInstance(com.networknt.schema.SpecVersion.VersionFlag.V202012)
                    .getSchema(schema);
            assertEquals(Set.of(),validator.validate(run));
        }
    }

    @Test void revisionsBackfillLiveWorkflowsAndDeletedWorkflowSnapshots() throws Exception {
        try (var connection=DriverManager.getConnection(postgres.getJdbcUrl(),"flowlab_app",appPassword);
             var sql=connection.prepareStatement("""
                select r.definition = s.definition_snapshot, r.name = s.workflow_name
                from simulation_runs s join workflow_revisions r
                on r.workflow_id=s.workflow_id and r.revision=s.workflow_revision where s.id=?
                """)) {
            for (UUID id:List.of(legacyRun,parallelHistory)) {
                sql.setObject(1,id);
                try (var rows=sql.executeQuery()) {
                    assertTrue(rows.next());
                    assertTrue(rows.getBoolean(1));
                    assertTrue(rows.getBoolean(2));
                }
            }
            try (var statement=connection.createStatement()) {
                for (String table:List.of("workflow_revisions","scenario_revisions")) {
                    assertEquals("42501",assertThrows(java.sql.SQLException.class,
                            ()->statement.executeUpdate("update "+table+" set name='changed' where false")).getSQLState());
                    assertEquals("42501",assertThrows(java.sql.SQLException.class,
                            ()->statement.executeUpdate("delete from "+table+" where false")).getSQLState());
                }
            }
        }
    }

    @Test void invalidScenarioRulesCannotAppendARevision() throws Exception {
        var wf=api(3,"POST","/workflows",Contract.object("{\"name\":\"Rules\",\"exampleId\":\"retry-payment\"}")).data;
        String path="/workflows/"+wf.get("id").asText()+"/scenarios";
        var draft=Contract.object("""
                {"name":"Rule bounds","rules":[{"actionId":"authorize","attempt":1,"durationMs":10}]}
                """);
        var saved=api(3,"POST",path,draft);
        assertEquals(201,saved.status);
        for (var extra:List.of(
                "{\"actionId\":\"authorize\",\"attempt\":1.0,\"outcome\":\"failed\"}",
                "{\"actionId\":\"missing\",\"attempt\":2,\"durationMs\":10}",
                "{\"actionId\":\"authorize\",\"attempt\":2,\"minDurationMs\":20}",
                "{\"actionId\":\"authorize\",\"attempt\":2,\"minDurationMs\":20,\"maxDurationMs\":10}")) {
            var edit=draft.deepCopy().put("expectedRevision",1);
            edit.withArray("rules").add(Contract.object(extra));
            assertEquals(422,api(3,"PUT",path+"/"+saved.data.get("scenarioId").asText(),edit).status);
        }
        assertEquals(saved.data,api(3,"GET",path,null).data.get(0));
    }

    @Test void immutableExperimentsCanBePairedAndReproducedAfterDeletion() throws Exception {
        var wf=api(3,"POST","/workflows",Contract.object("{\"name\":\"Seeded\",\"exampleId\":\"retry-payment\"}")).data;
        String workflow="/workflows/"+wf.get("id").asText(), scenarios=workflow+"/scenarios";
        var create=Contract.object("""
          {"name":"Payment latency","rules":[{"actionId":"authorize","attempt":1,"minDurationMs":20,"maxDurationMs":120,"outcome":"succeeded"}]}
          """);
        var scenario=api(3,"POST",scenarios,create);
        assertEquals(201,scenario.status,scenario.toString());
        var req=request();
        req.putObject("experiment").put("scenarioId",scenario.data.get("scenarioId").asText()).put("revision",1).put("seed","0011223344556677");
        var baseline=api(3,"POST",workflow+"/runs",req);
        assertEquals(201,baseline.status,baseline.toString());
        assertFormatThreeRun(baseline.data);
        assertEquals(47,baseline.data.get("virtualDurationMs").asInt());
        var conflict=req.deepCopy();
        ((ObjectNode)conflict.get("experiment")).put("seed","ffffffffffffffff");
        assertEquals(409,api(3,"POST",workflow+"/runs",conflict).status);
        String scenarioPath=scenarios+"/"+scenario.data.get("scenarioId").asText();
        var update=create.deepCopy().put("expectedRevision",1).put("name","Edited scenario");
        var race=race(()->api(3,"PUT",scenarioPath,update),()->api(3,"PUT",scenarioPath,update));
        assertEquals(List.of(200,409),race.stream().map(Reply::status).sorted().toList());
        ((ObjectNode)conflict.get("experiment")).put("seed","0011223344556677").put("revision",2);
        assertEquals(409,api(3,"POST",workflow+"/runs",conflict).status);
        assertEquals(204,api(3,"DELETE",scenarioPath+"?expectedRevision=2",null).status);
        assertTrue(api(3,"GET",scenarios,null).data.isEmpty());

        var graph=(ObjectNode)wf.get("definition").deepCopy();
        var extra=((ObjectNode)graph.at("/nodes/1")).deepCopy().put("id","audit").put("label","Audit");
        extra.putObject("config").put("outcome","succeeded").put("durationMs",11);
        graph.withArray("nodes").add(extra);
        ((ObjectNode)graph.at("/edges/0")).put("target","audit");
        graph.withArray("edges").addObject().put("id","from-audit").put("source","audit").put("sourcePort","next").put("target","authorize");
        var edit=Contract.JSON.createObjectNode().put("name","Edited workflow").put("expectedRevision",1);
        edit.set("definition",graph);
        assertEquals(200,api(3,"PUT",workflow,edit).status);
        assertEquals(204,api(3,"DELETE",workflow+"?expectedRevision=2",null).status);
        assertEquals("[2,1]",api(3,"GET",workflow+"/revisions",null).data.toString());
        String source="/runs/"+baseline.data.get("id").asText();
        var repeat=Contract.JSON.createObjectNode().put("runId",UUID.randomUUID().toString());
        var replay=api(3,"POST",source+"/reproduce",repeat);
        assertEquals(201,replay.status,replay.toString());
        assertEquals(baseline.data.get("trace"),replay.data.get("trace"));
        assertEquals(baseline.data.get("experiment"),replay.data.get("experiment"));
        var compare=repeat.deepCopy().put("runId",UUID.randomUUID().toString()).put("candidateRevision",2);
        var result=api(3,"POST",source+"/compare",compare);
        assertEquals(201,result.status,result.toString());
        assertEquals(58,result.data.get("virtualDurationMs").asInt());
        assertEquals(baseline.data.get("trace").valueStream().filter(e->e.has("injection")).findFirst().orElseThrow().get("injection"),
                result.data.get("trace").valueStream().filter(e->e.has("injection")).findFirst().orElseThrow().get("injection"));
        assertEquals(200,api(3,"POST",source+"/compare",compare).status);
        assertEquals(404,api(3,"POST",source+"/compare",compare.deepCopy().put("runId",UUID.randomUUID().toString()).put("candidateRevision",9)).status);
    }

    private List<Reply> race(Callable<Reply> left,Callable<Reply> right) throws Exception {
        var start=new CyclicBarrier(2);
        try (var threads=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=threads.submit(() -> {start.await(); return left.call();});
            var b=threads.submit(() -> {start.await(); return right.call();});
            return List.of(a.get(30,TimeUnit.SECONDS),b.get(30,TimeUnit.SECONDS));
        }
    }

    @Test void incompleteDraftCanBeSavedAndRejectedRunCanBeRetried() throws Exception {
        var workflow=payment();
        var path="/workflows/"+workflow.path("id").asText();
        var edit=Contract.object("{\"expectedRevision\":1,\"name\":\"Draft\",\"definition\":{\"schemaVersion\":1,\"nodes\":[],\"edges\":[]}}");
        assertFalse(api("PUT",path,edit).data.at("/validation/runnable").asBoolean());
        var req=request().put("expectedRevision",2);
        assertEquals(422,api("POST",path+"/runs",req).status);
        assertEquals(404,api("GET","/runs/"+req.path("runId").asText(),null).status);
        edit.set("definition",workflow.get("definition"));
        edit.put("expectedRevision",2);
        assertEquals(200,api("PUT",path,edit).status);
        req.put("expectedRevision",3);
        assertEquals(201,api("POST",path+"/runs",req).status);
    }

    @Test void appRoleCannotModifyRunRowsAndInsertFailureRollsBack() throws Exception {
        var path="/workflows/"+payment().path("id").asText()+"/runs";
        var req=request();
        try (var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
             var sql=connection.createStatement()) {
            sql.execute("alter table simulation_runs add constraint test_reject_one check (id <> '"+req.path("runId").asText()+"')");
            try { assertEquals(500,api("POST",path,req).status); }
            finally { sql.execute("alter table simulation_runs drop constraint test_reject_one"); }
        }
        assertEquals(404,api("GET","/runs/"+req.path("runId").asText(),null).status);
        assertEquals(201,api("POST",path,req).status);
        try (var connection=DriverManager.getConnection(postgres.getJdbcUrl(),"flowlab_app",appPassword);
             var sql=connection.createStatement()) {
            assertThrows(java.sql.SQLException.class,() -> sql.executeUpdate("update simulation_runs set status='failed' where false"));
            assertThrows(java.sql.SQLException.class,() -> sql.executeUpdate("delete from simulation_runs where false"));
        }
    }
}
