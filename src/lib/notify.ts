// Notify + log. Wraps Quasar's $q.notify so every toast the app shows (success
// or error) is also recorded in the activity log. The log write is
// fire-and-forget — it must never block or break showing the toast, and it does
// nothing outside Tauri (the invoke simply rejects and is swallowed).

import type { QVueGlobals } from "quasar";
import { api } from "./api";

type NotifyArg = Parameters<QVueGlobals["notify"]>[0];

export function notify($q: QVueGlobals, opts: NotifyArg) {
  const type = typeof opts === "string" ? "info" : opts.type ?? "info";
  const message = typeof opts === "string" ? opts : String(opts.message ?? "");
  void api.logEvent(`notify.${type}: ${message}`).catch(() => {});
  return $q.notify(opts);
}
