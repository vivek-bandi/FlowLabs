package dev.flowlab.api;

import dev.flowlab.runs.Runs;
import dev.flowlab.runs.TraceAnalysis;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
public class AnalysisApi {
    private final Runs runs;
    public AnalysisApi(Runs runs) { this.runs = runs; }

    @GetMapping("/api/v{version:[23]}/runs/{id}/analysis")
    public TraceAnalysis analysis(@PathVariable int version,@PathVariable UUID id) {
        return TraceAnalysis.from(runs.get(version,id).get("trace"));
    }
}
