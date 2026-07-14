// Fire-and-forget structured logging for frontend-only activity. Backend IPC
// operations are traced in Rust and should not be duplicated here.
import { api, type LogLevel } from "./api";

export type DebugField = string | number | boolean | null | undefined;
export type DebugFields = Record<string, DebugField>;

const FORBIDDEN_FIELD = /(^|_)(amount|content|description|filename|label|message|name|note|notes|path|query|search|text|uri|value)(_|$)/;

function token(value: string, fallback: string): string {
  const cleaned = value.trim().toLowerCase().replace(/[^a-z0-9_.:-]+/g, "_").slice(0, 48);
  return cleaned || fallback;
}

function fieldValue(value: Exclude<DebugField, undefined>): string {
  if (value === null) return "null";
  if (typeof value === "number") return Number.isFinite(value) ? String(value) : "invalid_number";
  if (typeof value === "boolean") return String(value);
  return JSON.stringify(value.replace(/[\r\n\t]+/g, " ").slice(0, 120));
}

export function formatDebugEvent(event: string, fields: DebugFields = {}): string {
  const parts = [token(event, "frontend_event")];
  for (const [rawKey, value] of Object.entries(fields)) {
    if (value === undefined) continue;
    const key = token(rawKey.replace(/([a-z0-9])([A-Z])/g, "$1_$2"), "field");
    if (FORBIDDEN_FIELD.test(key)) continue;
    parts.push(`${key}=${fieldValue(value)}`);
  }
  return parts.join(" ");
}

export function debugErrorKind(error: unknown): string {
  if (typeof error === "object" && error !== null) {
    const kind = (error as { kind?: unknown }).kind;
    if (typeof kind === "string") return token(kind, "unknown");
    if (error instanceof Error) return token(error.name, "error");
  }
  return token(typeof error, "unknown");
}

export function debugLog(
  level: LogLevel,
  service: string,
  event: string,
  fields: DebugFields = {}
): void {
  void api
    .logEvent(level, token(service, "frontend"), formatDebugEvent(event, fields))
    .catch(() => {});
}
