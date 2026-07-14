// Central notification wrapper. Toast text is deliberately not copied into the
// debug log: it may contain user-entered names, searches, or backend details.

import type { QVueGlobals } from "quasar";

type NotifyArg = Parameters<QVueGlobals["notify"]>[0];

export function notify($q: QVueGlobals, opts: NotifyArg) {
  return $q.notify(opts);
}
