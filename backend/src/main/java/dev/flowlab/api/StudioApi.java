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
@RequestMapping("/api/v1")
public class StudioApi {
    private final Workflows workflows;
    private final Runs runs;
    private final Contract contract;
    private final Validation validation;
    public StudioApi(Workflows workflows,Runs runs,Contract contract,Validation validation) {
        this.workflows=workflows; this.runs=runs; this.contract=contract; this.validation=validation;
    }
    private JsonNode body(String schema,HttpServletRequest request) throws IOException {
        var doc=contract.read(request);
        contract.require(schema,doc);
        return doc;
    }
    @GetMapping("/workflows") public Object workflows() { return workflows.list(); }
    @PostMapping(value="/workflows",consumes="application/json") @ResponseStatus(HttpStatus.CREATED)
    public Object create(HttpServletRequest request) throws IOException {
        var doc=body("CreateWorkflow",request);
        return workflows.view(workflows.create(doc.path("name").asText(),doc.path("exampleId").asText(null),doc.get("definition")));
    }
    @GetMapping("/workflows/{id}") public Object getWorkflow(@PathVariable UUID id) {
        return workflows.view(workflows.get(id,false));
    }
    @PutMapping(value="/workflows/{id}",consumes="application/json")
    public Object save(@PathVariable UUID id,HttpServletRequest request) throws IOException {
        return workflows.view(workflows.save(id,body("SaveWorkflow",request)));
    }
    @PostMapping(value="/workflows/{id}/duplicate",consumes="application/json") @ResponseStatus(HttpStatus.CREATED)
    public Object duplicate(@PathVariable UUID id,HttpServletRequest request) throws IOException {
        return workflows.view(workflows.duplicate(id,body("RevisionRequest",request).path("expectedRevision").asLong()));
    }
    @DeleteMapping("/workflows/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id,@RequestParam long expectedRevision) { workflows.delete(id,expectedRevision); }
    @PostMapping(value="/validation",consumes="application/json")
    public Object validate(HttpServletRequest request) throws IOException { return validation.check(contract.read(request)).report(); }
    @PostMapping(value="/workflows/{id}/runs",consumes="application/json")
    public ResponseEntity<?> submit(@PathVariable UUID id,HttpServletRequest request) throws IOException {
        var submission=runs.submit(id,body("RunRequest",request));
        return ResponseEntity.status(submission.created()?201:200).body(submission.run());
    }
    @GetMapping("/runs/{id}") public Object getRun(@PathVariable UUID id) { return runs.get(id); }
    @GetMapping("/runs") public Object history() { return runs.list(); }
}
