package dev.flowlab.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.flowlab.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

@Service
public class Workflows {
    private final JdbcClient db;
    private final Validation validation;
    private final Map<String,JsonNode> examples = new HashMap<>();

    public Workflows(JdbcClient db, Validation validation) throws IOException {
        this.db = db;
        this.validation = validation;
        try (var stream = getClass().getResourceAsStream("/contracts/fixtures/payment/workflow.json")) {
            examples.put("payment-processing", Contract.JSON.readTree(stream).get("definition"));
        }
        try (var stream = getClass().getResourceAsStream("/contracts/fixtures/fulfillment/workflow.json")) {
            examples.put("order-fulfillment",Contract.JSON.readTree(stream));
        }
        for (var key : List.of("retry-payment","payment-reservation")) {
            try (var stream = getClass().getResourceAsStream("/contracts/fixtures/"+key+"/workflow.json")) {
                examples.put(key,Contract.JSON.readTree(stream));
            }
        }
        for (var key : List.of("order-processing","notification-delivery","user-registration","document-approval")) {
            try (var stream = getClass().getResourceAsStream("/examples/" + key + ".json")) {
                examples.put(key, Contract.JSON.readTree(stream));
            }
        }
    }
    public record Snapshot(UUID id,String name,long revision,JsonNode definition) {}
    public record Saved(Snapshot snapshot,String createdAt,String updatedAt) {}
    private Saved row(ResultSet r,int index) throws SQLException {
        return new Saved(new Snapshot(r.getObject("id",UUID.class),r.getString("name"),r.getLong("revision"),
                Contract.object(r.getString("definition"))),r.getTimestamp("created_at").toInstant().toString(),
                r.getTimestamp("updated_at").toInstant().toString());
    }
    public Saved get(int version,UUID id,boolean lock) {
        return db.sql("select * from workflows where id=? and definition->'schemaVersion'=to_jsonb(cast(? as integer))" + (lock ? " for share" : ""))
                .params(id,version).query(this::row).optional().orElseThrow(Workflows::missing);
    }
    public List<Long> revisions(UUID workflow) {
        return db.sql("select revision from workflow_revisions where workflow_id=? and definition->'schemaVersion'='3'::jsonb order by revision desc")
                .param(workflow).query(Long.class).list();
    }
    public Snapshot archived(UUID id,long revision) {
        return db.sql("select name,definition from workflow_revisions where workflow_id=? and revision=? and definition->'schemaVersion'='3'::jsonb")
                .params(id,revision).query((r,i)->new Snapshot(id,r.getString("name"),revision,Contract.object(r.getString("definition"))))
                .optional().orElseThrow(()->new Problem(404,"REVISION_NOT_FOUND","This workflow revision was never captured."));
    }
    public ObjectNode view(Saved saved) {
        ObjectNode doc = Contract.JSON.valueToTree(saved.snapshot());
        doc.put("createdAt",saved.createdAt()).put("updatedAt",saved.updatedAt());
        doc.set("validation",Contract.JSON.valueToTree(validation.check(saved.snapshot().definition()).report()));
        return doc;
    }
    public List<?> list(int version) {
        return db.sql("""
                select id, name, revision, updated_at, jsonb_array_length(definition->'nodes') as count
                from workflows where definition->'schemaVersion'=to_jsonb(cast(? as integer)) order by updated_at desc, id desc
                """).param(version).query((r,i) -> Map.of("id",r.getObject("id"),"name",r.getString("name"),"revision",r.getLong("revision"),
                "updatedAt",r.getTimestamp("updated_at").toInstant().toString(),"nodeCount",r.getInt("count"))).list();
    }
    public Saved create(int version,String name,String example,JsonNode draft) {
        if (draft != null) {
            var checked = validation.check(draft,version);
            if (!checked.structure().isEmpty()) throw Problem.invalid(checked.structure());
            return insert(name,draft);
        }
        var definition = example == null ? Contract.object("{\"nodes\":[],\"edges\":[]}").put("schemaVersion",version) : examples.get(example);
        return insert(name,definition);
    }
    private Saved insert(String name, JsonNode definition) {
        return db.sql("insert into workflows(id,name,definition) values(?,?,?::jsonb) returning *")
                .params(UUID.randomUUID(),name,definition.toString()).query(this::row).single();
    }
    @Transactional
    public Saved save(int version,UUID id,JsonNode data) {
        var checked = validation.check(data.get("definition"),version);
        if (!checked.structure().isEmpty()) throw Problem.invalid(checked.structure());
        return db.sql("""
                update workflows set name=?,definition=?::jsonb,revision=revision+1,updated_at=clock_timestamp()
                where id=? and revision=? and definition->'schemaVersion'=to_jsonb(cast(? as integer)) returning *
                """).params(data.get("name").asText(),data.get("definition").toString(),id,data.get("expectedRevision").asLong(),version)
                .query(this::row).optional().orElseThrow(() -> conflictOrMissing(version,id));
    }
    @Transactional
    public Saved duplicate(int version,UUID id,long revision) {
        var saved = get(version,id,true).snapshot();
        if (saved.revision()!=revision) throw Problem.stale();
        return insert(saved.name()+" (copy)",saved.definition());
    }
    @Transactional
    public void delete(int version,UUID id,long revision) {
        if (db.sql("delete from workflows where id=? and revision=? and definition->'schemaVersion'=to_jsonb(cast(? as integer))").params(id,revision,version).update()==0)
            throw conflictOrMissing(version,id);
    }
    private Problem conflictOrMissing(int version,UUID id) {
        get(version,id,false);
        return Problem.stale();
    }
    public static Problem missing() { return new Problem(404,"WORKFLOW_NOT_FOUND","Workflow no longer exists."); }
}
