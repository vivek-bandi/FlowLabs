import type { Issue } from "./model";
export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
    readonly issues: Issue[],
    readonly code?: string,
  ) {
    super(message);
  }
}
const requested = new URLSearchParams(location.search).get("format");
export const format = requested === "3" ? 3 : requested === "2" ? 2 : 1;
export const studioLink = (path: string, version = format) =>
  path + (version === 1 ? "" : "?format=" + version);
export async function api<T>(
  path: string,
  method = "GET",
  data?: unknown,
  version = format,
): Promise<T> {
  const response = await fetch("/api/v" + version + path, {
    method,
    headers: data === undefined ? {} : { "Content-Type": "application/json" },
    body: data === undefined ? undefined : JSON.stringify(data),
  });
  if (!response.ok) {
    const problem = await response.json().catch(() => ({}));
    throw new ApiError(
      response.status,
      problem.message ?? "Request failed (" + response.status + ")",
      problem.issues ?? [],
      problem.code,
    );
  }
  return response.status === 204
    ? (undefined as T)
    : ((await response.json()) as T);
}
