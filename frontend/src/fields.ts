import type { Fields, Scalar } from "./model";

// Move the decimal point on the original digits before converting to binary64.
export function exactInteger(token: string): number {
  const match = /^(-?)(0|[1-9]\d*)(?:\.(\d+))?(?:[eE]([+-]?\d+))?$/.exec(token);
  if (!match || match[0] !== token) throw Error("Enter a JSON integer.");
  const fraction = match[3] ?? "";
  const digits = (match[2] + fraction).replace(/^0+/, "");
  if (!digits) return 0;
  const significant = digits.replace(/0+$/, "");
  const zeros = digits.length - significant.length + Number(match[4] ?? 0) - fraction.length;
  if (zeros < 0 || significant.length + zeros > 16)
    throw Error("Enter an exact safe integer.");
  const value = Number(match[1] + significant + "0".repeat(zeros));
  if (!Number.isSafeInteger(value)) throw Error("Integer exceeds the safe range.");
  return value;
}

// The field contract permits only a flat JSON object; strings use native JSON decoding.
export function parseFields(text: string): Fields {
  if (new TextEncoder().encode(text).length > 512 * 1024) throw Error("Input is too large.");
  const token = /[ \r\n\t]*(\{|\}|:|,|"(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*"|true|false|-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?)/y;
  const next = () => token.exec(text)?.[1];
  const invalid = () => Error("Expected a flat JSON object with scalar fields.");
  const decode = (s:string):string => {
    const decoded:string = JSON.parse(s);
    if (/[\u0000\uD800-\uDFFF]/u.test(decoded)) throw Error("Invalid Unicode in field.");
    return decoded;
  };
  if (next() !== "{") throw invalid();
  const fields: Fields = Object.create(null);
  let key = next();
  if (key !== "}") {
    while (true) {
      if (!key?.startsWith('"') || next() !== ":") throw invalid();
      const name = decode(key);
      if (Object.hasOwn(fields,name)) throw Error("Duplicate field: " + name);
      const raw = next();
      if (raw === undefined) throw invalid();
      let value: Scalar;
      if (raw.startsWith('"')) value = decode(raw);
      else if (raw === "true" || raw === "false") value = raw === "true";
      else value = exactInteger(raw);
      fields[name] = value;
      const separator = next();
      if (separator === "}") break;
      if (separator !== ",") throw invalid();
      key = next();
    }
  }
  if (!/^[ \t\r\n]*$/.test(text.slice(token.lastIndex))) throw invalid();
  if (new TextEncoder().encode(JSON.stringify(fields)).length > 16384) throw Error("Fields exceed 16 KiB.");
  return fields;
}
