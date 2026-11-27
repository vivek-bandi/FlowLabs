import { readFileSync } from "node:fs";
import { it, expect } from "vitest";
import {parseFields} from "./fields";
const cases = JSON.parse(readFileSync(new URL("../../docs/fixtures/json-fields.json",import.meta.url),"utf8")) as {raw:string;value?:object}[];
for(const sample of cases) it(sample.raw,()=>{
  if(sample.value) expect(parseFields(sample.raw)).toEqual(sample.value);
  else expect(()=>parseFields(sample.raw)).toThrow();
});
