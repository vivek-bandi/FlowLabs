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
    @DynamicPropertySource static void database(DynamicPropertyRegistry props) throws Exception {
        postgres.start();
        try (var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
             var sql=connection.createStatement()) {
            sql.execute("create role flowlab_app login password '" + appPassword + "'");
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
        var builder=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/v1"+path))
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

    @Test void competingPayloadsHaveOneWinner() throws Exception {
        var path="/workflows/"+payment().path("id").asText()+"/runs";
        var first=request();
        var other=first.deepCopy().put("failActionId","authorize");
        var results=race(() -> api("POST",path,first),() -> api("POST",path,other));
        assertEquals(List.of(201,409),results.stream().map(Reply::status).sorted().toList(),results.toString());
        assertEquals("RUN_ID_CONFLICT",results.stream().filter(r -> r.status==409).findFirst().orElseThrow().data.path("code").asText());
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
