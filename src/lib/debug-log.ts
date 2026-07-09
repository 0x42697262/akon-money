// Fire-and-forget debug logging for UI instrumentation. The backend no-ops when
// debug logging is disabled, and failures are swallowed so logging never affects
// navigation or rendering.
import { api, type LogLevel } from "./api";

export function debugLog(level: LogLevel, service: string, message: string): void {
  void api.logEvent(level, service, message).catch(() => {});
}
