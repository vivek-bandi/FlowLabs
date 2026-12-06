package dev.flowlab;

import com.fasterxml.jackson.databind.JsonNode;
import dev.flowlab.api.Contract;
import dev.flowlab.simulation.ScenarioSampler;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScenarioSamplerTest {
    @Test void independentlyCalculatedVectorsAndUnrelatedDraws() throws Exception {
        var vectors=Contract.JSON.readTree(Path.of("../docs/fixtures/scenarios/sampler-v1.json").toFile());
        for(var v:vectors) {
            String id=v.get("actionId").asText(),seed=v.get("seed").asText();
            var lane=v.get("lane").valueStream().map(JsonNode::asText).toList();
            int attempt=v.get("attempt").asInt();
            var rules=Contract.JSON.createArrayNode();
            rules.addObject().put("actionId",id).put("attempt",attempt).put("failureBps",v.get("bps").asInt())
                    .put("minDurationMs",20).put("maxDurationMs",120);
            rules.addObject().put("actionId","unrelated").put("attempt",1).put("failureBps",5000);
            var sampler=new ScenarioSampler(seed,rules);
            sampler.evidence("unrelated",List.of(),1);
            var result=sampler.evidence(id,lane,attempt);
            assertEquals(v.get("durationMs"),result.get("durationMs"));
            assertEquals(v.get("draw"),result.get("failureDraw"));
            assertEquals(v.get("failed").asBoolean(),result.has("outcome"));
            assertEquals(result,new ScenarioSampler(seed,rules).evidence(id,lane,attempt));
        }
    }
    @Test void explicitOverridesTakePrecedenceInBothDimensions() throws Exception {
        var rules=Contract.JSON.readTree("""
          [{"actionId":"charge","attempt":1,"outcome":"succeeded","failureBps":10000,
            "durationMs":0,"minDurationMs":100,"maxDurationMs":200}]
          """);
        var result=new ScenarioSampler("0123456789abcdef",rules).evidence("charge",List.of(),1);
        assertFalse(result.has("failureDraw"));
        assertEquals(0,result.get("durationMs").asInt());
        assertEquals("succeeded",result.get("outcome").asText());
    }
}
