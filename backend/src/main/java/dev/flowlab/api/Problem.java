package dev.flowlab.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public class Problem extends RuntimeException {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Issue(String code, String message, String path, String nodeId, String edgeId) {}
    public final int status;
    public final String code;
    public final List<Issue> issues;
    public Problem(int status, String code, String message, List<Issue> issues) {
        super(message);
        this.status = status;
        this.code = code;
        this.issues = List.copyOf(issues);
    }
    public Problem(int status, String code, String message) { this(status, code, message, List.of()); }
    public static Problem stale() { return new Problem(409,"STALE_REVISION","This workflow changed. Reload the saved revision."); }
    public static Problem invalid(List<Issue> issues) { return new Problem(422,"VALIDATION_FAILED","Resolve the workflow issues before continuing.",issues); }
    public static Problem tooLarge() { return new Problem(413,"PAYLOAD_TOO_LARGE","The JSON document exceeds its size limit."); }
}
