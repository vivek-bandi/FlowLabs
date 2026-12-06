package dev.flowlab.api;

import com.fasterxml.jackson.databind.JsonNode;
import dev.flowlab.runs.*;
import dev.flowlab.workflow.Workflows;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.UUID;

@RestController
@RequestMapping("/api/v3")
public class ExperimentApi {
    private final Contract contract;
    private final Workflows workflows;
    private final Scenarios scenarios;
    private final Runs runs;
    public ExperimentApi(Contract contract,Workflows workflows,Scenarios scenarios,Runs runs) {
        this.contract=contract;this.workflows=workflows;this.scenarios=scenarios;this.runs=runs;
    }
    private JsonNode body(String type,HttpServletRequest request) throws IOException {
        var doc=contract.read(request);contract.require(3,type,doc);return doc;
    }
    @GetMapping("/workflows/{id}/revisions")
    public Object revisions(@PathVariable UUID id){return workflows.revisions(id);}
    @GetMapping("/workflows/{id}/scenarios")
    public Object list(@PathVariable UUID id){return scenarios.list(id);}
    @PostMapping(value="/workflows/{id}/scenarios",consumes="application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public Object create(@PathVariable UUID id,HttpServletRequest req)throws IOException {
        return scenarios.save(id,null,body("CreateScenario",req));
    }
    @PutMapping(value="/workflows/{id}/scenarios/{scenario}",consumes="application/json")
    public Object update(@PathVariable UUID id,@PathVariable UUID scenario,HttpServletRequest req)throws IOException {
        return scenarios.save(id,scenario,body("SaveScenario",req));
    }
    @DeleteMapping("/workflows/{id}/scenarios/{scenario}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id,@PathVariable UUID scenario,@RequestParam long expectedRevision){
        scenarios.delete(id,scenario,expectedRevision);
    }
    @PostMapping(value="/runs/{id}/reproduce",consumes="application/json")
    public ResponseEntity<?> reproduce(@PathVariable UUID id,HttpServletRequest req)throws IOException {
        return response(runs.repeat(id,body("ReproduceRequest",req)));
    }
    @PostMapping(value="/runs/{id}/compare",consumes="application/json")
    public ResponseEntity<?> compare(@PathVariable UUID id,HttpServletRequest req)throws IOException {
        return response(runs.repeat(id,body("CompareRequest",req)));
    }
    private static ResponseEntity<?> response(Runs.Submission result) {
        return ResponseEntity.status(result.created()?201:200).body(result.run());
    }
}
