import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
const read = p => JSON.parse(readFileSync(new URL("../"+p,import.meta.url)));
test("parallel contract and worked example preserve explicit version boundaries",()=>{
 const old=read("docs/openapi.json"),api=read("docs/openapi-v2.json"),g=read("docs/fixtures/fulfillment/workflow.json"),expected=read("docs/fixtures/fulfillment/expected.json");
 assert.equal(old.components.schemas.Run.properties.engineVersion.const,"1");
 assert.equal(api.components.schemas.Definition.properties.schemaVersion.const,g.schemaVersion);
 assert.equal(api.components.schemas.Run.properties.traceFormatVersion.const,2);
 const nodes=Object.fromEntries(g.nodes.map(n=>[n.id,n]));
 const fork=nodes.dispatch;
 for(const branch of fork.config.branches){
   const first=g.edges.find(e=>e.source===fork.id && e.sourcePort===branch);
   assert.equal(g.edges.find(e=>e.source===first.target).target,fork.config.joinId);
   assert.equal(nodes.prepare.config.durationMs+nodes[first.target].config.durationMs,expected.arrivalMs[branch]);
 }
 assert.equal(Math.max(...Object.values(expected.arrivalMs)),expected.joinAtMs);
 assert.equal(expected.joinAtMs+nodes.finalize.config.durationMs,expected.durationMs);
});

test("reliability examples use opt-in policies and have independently checkable timings",()=>{
 const api=read("docs/openapi-v3.json"),s=api.components.schemas;
 assert.equal(s.Definition.properties.schemaVersion.const,3);
 assert.equal(s.Run.properties.traceFormatVersion.const,3);
 assert.equal(s.Run.properties.engineVersion.const,"3");
 assert.equal(read("docs/openapi-v2.json").components.schemas.ActionConfig.properties.policy,undefined);
 const retry=read("docs/fixtures/retry-payment/workflow.json").nodes.find(n=>n.id==="authorize").config;
 assert.equal(retry.policy.maxAttempts,2);
 assert.equal(retry.policy.transientFailures,1);
 assert.equal(2*retry.durationMs+retry.policy.backoffMs,80);
 const nodes=Object.fromEntries(read("docs/fixtures/payment-reservation/workflow.json").nodes.map(n=>[n.id,n.config]));
 assert.equal(nodes.finalize.outcome,"failed");
 assert.equal(nodes.authorize.compensation.outcome,"failed");
 assert.equal(nodes.reserve.compensation.outcome,"succeeded");
 assert.equal(nodes.prepare.durationMs+Math.max(nodes.reserve.durationMs,nodes.authorize.durationMs)+nodes.finalize.durationMs+
              nodes.reserve.compensation.durationMs+nodes.authorize.compensation.durationMs,162);
});
