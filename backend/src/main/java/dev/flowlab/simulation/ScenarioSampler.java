package dev.flowlab.simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.*;

/** Version 1 of the keyed draw protocol. Independent of traversal order and machine state. */
public final class ScenarioSampler {
    private record Target(String action,int attempt) {}
    private final Map<Target,JsonNode> rules=new HashMap<>();
    private final byte[] seed;

    public ScenarioSampler(String hexSeed,JsonNode rules) {
        this.seed=HexFormat.of().parseHex(hexSeed);
        for (var rule:rules) this.rules.put(new Target(rule.get("actionId").asText(),rule.get("attempt").asInt()),rule);
    }

    public ObjectNode evidence(String id,List<String> lane,int attempt) {
        var rule=rules.get(new Target(id,attempt));
        if (rule==null) return null;
        var evidence=JsonNodeFactory.instance.objectNode();
        evidence.set("rule",rule);
        if (rule.has("outcome")) evidence.put("outcome",rule.get("outcome").asText());
        else if (rule.has("failureBps")) {
            int sample=uniform(id,lane,attempt,"failure",10000);
            evidence.put("failureDraw",sample);
            if (sample<rule.get("failureBps").asInt()) evidence.put("outcome","failed");
        }
        if (rule.has("durationMs")) evidence.put("durationMs",rule.get("durationMs").asInt());
        else if (rule.has("maxDurationMs")) {
            int low=rule.get("minDurationMs").asInt();
            evidence.put("durationMs",low+uniform(id,lane,attempt,"duration",rule.get("maxDurationMs").asInt()-low+1));
        }
        return evidence;
    }

    private int uniform(String id,List<String> lane,int attempt,String purpose,int bound) {
        long limit=(1L<<32)-(1L<<32)%bound;
        try {
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(seed,"HmacSHA256"));
            for (int counter=0;counter<64;counter++) {
                var buffer=new ByteArrayOutputStream();
                var out=new DataOutputStream(buffer);
                string(out,id);
                out.writeInt(lane.size());
                for(String part:lane) string(out,part);
                out.writeInt(attempt);
                string(out,purpose);
                out.writeInt(counter);
                long n=Integer.toUnsignedLong(ByteBuffer.wrap(mac.doFinal(buffer.toByteArray())).getInt());
                if(n<limit) return (int)(n%bound);
            }
            throw new Engine.Limit("Scenario draw exceeded its rejection budget.");
        } catch(IOException | GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
    private static void string(DataOutputStream out,String value) throws IOException {
        byte[] bytes=value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }
}
