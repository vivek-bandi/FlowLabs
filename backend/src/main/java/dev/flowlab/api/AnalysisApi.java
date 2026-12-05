package dev.flowlab.api;

import dev.flowlab.runs.Runs;
import dev.flowlab.runs.TraceAnalysis;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
public class AnalysisApi {
    private final Runs runs;
    public AnalysisApi(Runs runs) { this.runs = runs; }

    @GetMapping("/api/v2/runs/{id}/analysis")
    public TraceAnalysis analysis(@PathVariable UUID id) {
        return TraceAnalysis.from(runs.get(2,id).get("trace"));
    }
}
