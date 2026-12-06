package dev.flowlab.api;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Component
public class Contract {
    public static final ObjectMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private final Map<String, JsonSchema> schemas = new HashMap<>();

    public Contract() throws IOException {
        loadSchemas(1,"openapi.json");
        loadSchemas(2,"openapi-v2.json");
        loadSchemas(3,"openapi-v3.json");
    }

    private void loadSchemas(int version,String filename) throws IOException {
        try (var resource = Contract.class.getResourceAsStream("/contracts/"+filename)) {
            var components = JSON.readTree(resource).get("components");
            var config = new SchemaValidatorsConfig();
            config.setPathType(PathType.JSON_POINTER);
            config.setFormatAssertionsEnabled(true);
            var factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
            var types=new ArrayList<>(List.of("CreateWorkflow","SaveWorkflow","Definition","RunRequest","Fields","RevisionRequest"));
            if(version==3) types.addAll(List.of("CreateScenario","SaveScenario","CompareRequest","ReproduceRequest"));
            for (String type : types) {
                var root = JSON.createObjectNode();
                root.set("components",components);
                root.put("$ref","#/components/schemas/" + type);
                schemas.put(version+type,factory.getSchema(root,config));
            }
        }
    }

    public JsonNode read(HttpServletRequest request) throws IOException {
        byte[] bytes = request.getInputStream().readNBytes(512 * 1024 + 1);
        if (bytes.length > 512 * 1024) throw Problem.tooLarge();
        try {
            var value = JSON.readTree(bytes);
            if (value == null || !value.isObject() || !safeText(value))
                throw new Problem(400,"MALFORMED_REQUEST","Expected a JSON object with valid Unicode strings.");
            normalizeIntegers(value);
            return value;
        } catch (JsonProcessingException e) {
            throw new Problem(400,"MALFORMED_REQUEST","Invalid JSON or duplicate field.");
        }
    }

    // JSON Schema integer is a mathematical type, independent of decimal spelling.
    private static void normalizeIntegers(JsonNode value) {
        if (value instanceof ObjectNode object) {
            object.fields().forEachRemaining(entry -> {
                var child=entry.getValue();
                if (child.isBigDecimal() && child.decimalValue().stripTrailingZeros().scale() <= 0
                        && child.canConvertToLong()) {
                    object.put(entry.getKey(),child.longValue());
                } else normalizeIntegers(child);
            });
        } else if (value.isArray()) value.forEach(Contract::normalizeIntegers);
    }

    private static boolean safeText(JsonNode node) {
        if (node.isTextual()) return safeString(node.textValue());
        if (node.isObject()) {
            var names = node.fieldNames();
            while (names.hasNext()) if (!safeString(names.next())) return false;
        }
        for (var child : node) if (!safeText(child)) return false;
        return true;
    }
    private static boolean safeString(String s) {
        return s.codePoints().noneMatch(c -> c == 0 || c >= 0xd800 && c <= 0xdfff);
    }

    public List<Problem.Issue> issues(String type, JsonNode data) {
        return issues(1,type,data);
    }
    public List<Problem.Issue> issues(int version,String type,JsonNode data) {
        return schemas.get(version+type).validate(data).stream().map(v -> {
            String path = v.getInstanceLocation().toString();
            String graphPath = path;
            JsonNode graph = data;
            if ((type.equals("SaveWorkflow") || type.equals("CreateWorkflow")) && path.startsWith("/definition/")) {
                graphPath = path.substring("/definition".length());
                graph = data.path("definition");
            } else if (!type.equals("Definition")) graphPath = "";
            var location = JsonPointer.compile(graphPath);
            String collection = location.getMatchingProperty();
            String owner = null;
            if ("nodes".equals(collection) || "edges".equals(collection)) {
                var items = graph.path(collection);
                var id = items.path(location.tail().getMatchingIndex()).path("id");
                if (id.isTextual() && !id.textValue().isEmpty()) {
                    int matches = 0;
                    for (var item : items) if (id.equals(item.path("id"))) matches++;
                    if (matches == 1) owner = id.textValue();
                }
            }
            return new Problem.Issue("INVALID_VALUE",v.getMessage(),path,
                    "nodes".equals(collection) ? owner : null, "edges".equals(collection) ? owner : null);
        }).sorted(Comparator.comparing(Problem.Issue::path).thenComparing(Problem.Issue::message)).toList();
    }
    public void require(String type, JsonNode data) {
        require(1,type,data);
    }
    public void require(int version,String type,JsonNode data) {
        var issues = issues(version,type,data);
        if (!issues.isEmpty()) throw Problem.invalid(issues);
    }
    public static void limit(JsonNode value,int bytes) {
        if (value.toString().getBytes(StandardCharsets.UTF_8).length > bytes) throw Problem.tooLarge();
    }
    public static ObjectNode object(String json) {
        try { return (ObjectNode) JSON.readTree(json); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Invalid stored JSON",e); }
    }
}
