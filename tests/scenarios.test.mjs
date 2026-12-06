import {test} from "node:test";
import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {createHmac} from "node:crypto";
const vectors=JSON.parse(readFileSync(new URL("../docs/fixtures/scenarios/sampler-v1.json",import.meta.url)));
const uint=n=>{const b=Buffer.alloc(4);b.writeUInt32BE(n);return b};
const string=s=>{const b=Buffer.from(s);return Buffer.concat([uint(b.length),b])};
function uniform(v,purpose,bound){
  for(let counter=0;counter<64;counter++){
    const key=Buffer.from(v.seed,"hex");
    const payload=Buffer.concat([string(v.actionId),uint(v.lane.length),...v.lane.map(string),uint(v.attempt),string(purpose),uint(counter)]);
    const n=createHmac("sha256",key).update(payload).digest().readUInt32BE();
    if(n<2**32-(2**32)%bound)return n%bound;
  }
  throw Error("Rejection budget exceeded");
}
test("sampling version 1 has portable failure and duration vectors",()=>{
  for(const v of vectors){
    assert.equal(uniform(v,"failure",10000),v.draw);
    assert.equal(v.draw<v.bps,v.failed);
    assert.equal(20+uniform(v,"duration",101),v.durationMs);
  }
});
