// Notify + log. Wraps Quasar's $q.notify so every toast the app shows (success
// or error) is also recorded in the debug log (as a "ui" service event). The
// log write is fire-and-forget — it must never block or break showing the
// toast, is a no-op when debug logging is off, and does nothing outside Tauri
// (the invoke simply rejects and is swallowed).

import type { QVueGlobals } from "quasar";
import { api, type LogLevel } from "./api";

type NotifyArg = Parameters<QVueGlobals["notify"]>[0];

// Map a Quasar notify type onto a debug-log level. Errors are ERROR, warnings
// WARN, everything else INFO.
function levelFor(type: string): LogLevel {
  if (type === "negative") return "ERROR";
  if (type === "warning") return "WARN";
  return "INFO";
}

export function notify($q: QVueGlobals, opts: NotifyArg) {
  const type = typeof opts === "string" ? "info" : opts.type ?? "info";
  const message = typeof opts === "string" ? opts : String(opts.message ?? "");
  // Fire-and-forget: the backend no-ops when debug logging is off, and any
  // failure here must never block showing the toast.
  void api.logEvent(levelFor(type), "ui", `${type}: ${message}`).catch(() => {});
  return $q.notify(opts);
}
