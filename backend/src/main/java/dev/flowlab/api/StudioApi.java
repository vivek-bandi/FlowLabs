package dev.flowlab.api;

import com.fasterxml.jackson.databind.JsonNode;
import dev.flowlab.runs.Runs;
import dev.flowlab.workflow.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.UUID;

@RestController
@RequestMapping("/api/v{version:[123]}")
public class StudioApi {
    private final Workflows workflows;
    private final Runs runs;
    private final Contract contract;
    private final Validation validation;
    public StudioApi(Workflows workflows,Runs runs,Contract contract,Validation validation) {
        this.workflows=workflows; this.runs=runs; this.contract=contract; this.validation=validation;
    }
    private JsonNode body(int version,String schema,HttpServletRequest request) throws IOException {
        var doc=contract.read(request);
        contract.require(version,schema,doc);
        return doc;
    }
    @GetMapping("/workflows") public Object workflows(@PathVariable int version) { return workflows.list(version); }
    @PostMapping(value="/workflows",consumes="application/json") @ResponseStatus(HttpStatus.CREATED)
    public Object create(@PathVariable int version,HttpServletRequest request) throws IOException {
        var doc=body(version,"CreateWorkflow",request);
        return workflows.view(workflows.create(version,doc.path("name").asText(),doc.path("exampleId").asText(null),doc.get("definition")));
    }
    @GetMapping("/workflows/{id}") public Object getWorkflow(@PathVariable int version,@PathVariable UUID id) {
        return workflows.view(workflows.get(version,id,false));
    }
    @PutMapping(value="/workflows/{id}",consumes="application/json")
    public Object save(@PathVariable int version,@PathVariable UUID id,HttpServletRequest request) throws IOException {
        return workflows.view(workflows.save(version,id,body(version,"SaveWorkflow",request)));
    }
    @PostMapping(value="/workflows/{id}/duplicate",consumes="application/json") @ResponseStatus(HttpStatus.CREATED)
    public Object duplicate(@PathVariable int version,@PathVariable UUID id,HttpServletRequest request) throws IOException {
        return workflows.view(workflows.duplicate(version,id,body(version,"RevisionRequest",request).path("expectedRevision").asLong()));
    }
    @DeleteMapping("/workflows/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable int version,@PathVariable UUID id,@RequestParam long expectedRevision) { workflows.delete(version,id,expectedRevision); }
    @PostMapping(value="/validation",consumes="application/json")
    public Object validate(@PathVariable int version,HttpServletRequest request) throws IOException { return validation.check(contract.read(request),version).report(); }
    @PostMapping(value="/workflows/{id}/runs",consumes="application/json")
    public ResponseEntity<?> submit(@PathVariable int version,@PathVariable UUID id,HttpServletRequest request) throws IOException {
        var submission=runs.submit(version,id,body(version,"RunRequest",request));
        return ResponseEntity.status(submission.created()?201:200).body(submission.run());
    }
    @GetMapping("/runs/{id}") public Object getRun(@PathVariable int version,@PathVariable UUID id) { return runs.get(version,id); }
    @GetMapping("/runs") public Object history(@PathVariable int version) { return runs.list(version); }
}
