package dev.flowlab.runs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.flowlab.api.*;
import dev.flowlab.workflow.Workflows;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class Scenarios {
    private final JdbcClient db;
    private final Workflows workflows;
    public Scenarios(JdbcClient db,Workflows workflows) { this.db=db; this.workflows=workflows; }

    private static final String DOC="jsonb_build_object('scenarioId',id,'revision',revision,'name',name,'rules',rules)::text";
    public List<ObjectNode> list(UUID workflow) {
        return db.sql("select "+DOC+" from (select distinct on(id) * from scenario_revisions where workflow_id=? order by id,revision desc) s where not deleted order by name,id")
                .param(workflow).query((r,i)->Contract.object(r.getString(1))).list();
    }
    public ObjectNode snapshot(UUID workflow,JsonNode ref) {
        var doc=db.sql("select "+DOC+" from scenario_revisions where workflow_id=? and id=? and revision=? and not deleted")
                .params(workflow,UUID.fromString(ref.get("scenarioId").asText()),ref.get("revision").asLong())
                .query((r,i)->Contract.object(r.getString(1))).optional().orElseThrow(Scenarios::missing);
        return doc.put("seed",ref.get("seed").asText()).put("samplingVersion",1);
    }

    @Transactional
    public ObjectNode save(UUID workflow,UUID id,JsonNode body) {
        var graph=workflows.get(3,workflow,true).snapshot().definition();
        var actions=new HashSet<String>();
        graph.get("nodes").forEach(n->{if(n.get("type").asText().equals("action")) actions.add(n.get("id").asText());});
        var targets=new HashSet<List<String>>();
        var rules=body.get("rules");
        Contract.limit(rules,16384);
        for(int i=0;i<rules.size();i++) {
            var rule=rules.get(i);
            String action=rule.get("actionId").asText();
            boolean valid=actions.contains(action) && targets.add(List.of(action,rule.get("attempt").asText()))
                    && rule.path("minDurationMs").asLong()<=rule.path("maxDurationMs").asLong();
            if(!valid) throw Problem.invalid(List.of(new Problem.Issue("SCENARIO_RULE","Choose an existing action, unique attempt and ordered duration range.","/rules/"+i,null,null)));
        }
        long revision=1;
        if(id==null) id=UUID.randomUUID();
        else revision=next(workflow,id,body.get("expectedRevision").asLong());
        int inserted=db.sql("insert into scenario_revisions(id,workflow_id,revision,name,rules) values(?,?,?,?,?::jsonb) on conflict do nothing")
                .params(id,workflow,revision,body.get("name").asText(),rules.toString()).update();
        if(inserted!=1) throw stale();
        return Contract.JSON.createObjectNode().put("scenarioId",id.toString()).put("revision",revision)
                .put("name",body.get("name").asText()).set("rules",rules);
    }
    @Transactional
    public void delete(UUID workflow,UUID id,long expected) {
        long revision=next(workflow,id,expected);
        if(db.sql("insert into scenario_revisions select id,?,workflow_id,name,rules,true from scenario_revisions where id=? and revision=? on conflict do nothing")
                .params(revision,id,expected).update()!=1) throw stale();
    }
    private long next(UUID workflow,UUID id,long expected) {
        long latest=db.sql("select case when deleted then 0 else revision end from scenario_revisions where id=? and workflow_id=? order by revision desc limit 1")
                .params(id,workflow).query(Long.class).optional().orElse(0L);
        if(latest==0) throw missing();
        if(latest!=expected) throw stale();
        return latest+1;
    }
    private static Problem stale() { return new Problem(409,"STALE_SCENARIO","Scenario changed. Reload before editing."); }
    private static Problem missing() { return new Problem(404,"SCENARIO_NOT_FOUND","Scenario revision does not exist."); }
}
