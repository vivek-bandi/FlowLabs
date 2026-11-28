package dev.flowlab.runs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.flowlab.api.*;
import dev.flowlab.simulation.Engine;
import dev.flowlab.workflow.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.*;
import java.util.*;

@Service
public class Runs {
    private final JdbcClient db;
    private final Workflows workflows;
    private final Validation validation;
    public Runs(JdbcClient db,Workflows workflows,Validation validation) {
        this.db=db; this.workflows=workflows; this.validation=validation;
    }
    public record Submission(boolean created,ObjectNode run) {}
    @Transactional
    public Submission submit(int version,UUID workflowId,JsonNode request) {
        UUID id = UUID.fromString(request.get("runId").asText());
        long revision = request.get("expectedRevision").asLong();
        var input = (ObjectNode) request.get("input");
        Contract.limit(input,16 * 1024);
        String failed = request.path("failActionId").asText(null);
        db.sql("select pg_advisory_xact_lock(?)").param(id.getMostSignificantBits()).query((r,i) -> true).single();
        var existing = find(id);
        if (existing.isPresent()) {
            var run = existing.get();
            var snapshot = run.get("workflow");
            boolean sameInput = run.get("input").equals((a,b) -> a.isNumber() && b.isNumber()
                    ? a.decimalValue().compareTo(b.decimalValue()) : (a.equals(b) ? 0 : 1),input);
            if (run.path("engineVersion").asInt()!=version || !workflowId.toString().equals(snapshot.path("id").asText()) || revision!=snapshot.path("revision").asLong()
                    || !sameInput || !Objects.equals(failed,run.path("failActionId").asText(null)))
                throw new Problem(409,"RUN_ID_CONFLICT","This run ID belongs to a different submission.");
            return new Submission(false,run);
        }
        var source = workflows.get(version,workflowId,true).snapshot();
        if (revision!=source.revision()) throw Problem.stale();
        var checked = validation.check(source.definition());
        if (!checked.report().runnable()) throw Problem.invalid(checked.report().issues());
        if (failed!=null && checked.graph().nodes().stream().noneMatch(n -> n.id().equals(failed) && n.type().equals("action")))
            throw Problem.invalid(List.of(new Problem.Issue("INVALID_OVERRIDE","Select an action in this revision.","/failActionId",null,null)));
        Engine.Result result;
        try { result=Engine.execute(checked.graph(),input,failed); }
        catch (Engine.Limit limit) { throw new Problem(422,"EXECUTION_LIMIT",limit.getMessage()); }
        var run = db.sql("""
                insert into simulation_runs(id,workflow_id,workflow_revision,workflow_name,definition_snapshot,
                    engine_version,input,fail_action_id,status,virtual_duration_ms,trace,trace_format_version)
                values(:id,:source,:revision,:name,cast(:graph as jsonb),:engine,cast(:input as jsonb),:fail,:status,:duration,cast(:trace as jsonb),:version)
                returning *
                """).param("id",id).param("source",workflowId).param("revision",revision).param("name",source.name())
                .param("graph",source.definition().toString()).param("engine",result.engineVersion()).param("input",input.toString())
                .param("fail",failed,Types.VARCHAR).param("status",result.status()).param("duration",result.virtualDurationMs())
                .param("version",version).param("trace",result.trace().toString()).query(this::row).single();
        return new Submission(true,run);
    }
    private ObjectNode row(ResultSet r,int index) throws SQLException {
        var doc = Contract.JSON.createObjectNode().put("id",r.getString("id")).put("engineVersion",r.getString("engine_version"))
                .put("status",r.getString("status")).put("virtualDurationMs",r.getLong("virtual_duration_ms"))
                .put("createdAt",r.getTimestamp("created_at").toInstant().toString());
        if (r.getInt("trace_format_version")!=1) doc.put("traceFormatVersion",r.getInt("trace_format_version"));
        doc.putObject("workflow").put("id",r.getString("workflow_id")).put("name",r.getString("workflow_name"))
                .put("revision",r.getLong("workflow_revision")).set("definition",Contract.object(r.getString("definition_snapshot")));
        doc.set("input",Contract.object(r.getString("input")));
        if (r.getString("fail_action_id")!=null) doc.put("failActionId",r.getString("fail_action_id"));
        try { doc.set("trace",Contract.JSON.readTree(r.getString("trace"))); }
        catch (java.io.IOException e) { throw new SQLException("Invalid stored trace",e); }
        return doc;
    }
    private Optional<ObjectNode> find(UUID id) {
        return db.sql("select * from simulation_runs where id=?").param(id).query(this::row).optional();
    }
    public ObjectNode get(int version,UUID id) {
        return find(id).filter(r->r.path("engineVersion").asInt()==version).orElseThrow(() -> new Problem(404,"RUN_NOT_FOUND","Run does not exist."));
    }
    public List<?> list(int version) {
        return db.sql("""
                select id, workflow_id, workflow_name, workflow_revision, status, virtual_duration_ms, created_at
                from simulation_runs where engine_version=? order by created_at desc,id desc
                """).param(String.valueOf(version)).query((r,i) -> Map.of("id",r.getString("id"),"workflowId",r.getString("workflow_id"),
                "workflowName",r.getString("workflow_name"),"revision",r.getLong("workflow_revision"),
                "status",r.getString("status"),"virtualDurationMs",r.getLong("virtual_duration_ms"),
                "createdAt",r.getTimestamp("created_at").toInstant().toString())).list();
    }
}
