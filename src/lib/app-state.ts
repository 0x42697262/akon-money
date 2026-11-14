import { api } from "./api";
import { debugErrorKind, debugLog } from "./debug-log";

export const APP_STATE_KEY_PREFIX = "akon-money";
export const EXPENSES_CACHE_KEY = "akon-money:expenses:v2";

const UNMIRRORED_KEYS: ReadonlySet<string> = new Set([EXPENSES_CACHE_KEY]);

export function isMirroredKey(key: string): boolean {
  return key.startsWith(APP_STATE_KEY_PREFIX) && !UNMIRRORED_KEYS.has(key);
}

export function mirrorToAppState(key: string, raw: string): void {
  if (!isMirroredKey(key)) return;
  void api.putAppState(key, raw).catch((error: unknown) => {
    debugLog("WARN", "app_state", "mirror_failed", { key, error_kind: debugErrorKind(error) });
  });
}

function trySetItem(key: string, raw: string): boolean {
  try {
    localStorage.setItem(key, raw);
    return true;
  } catch {
    return false;
  }
}

export function writeStoredItem(key: string, raw: string): void {
  trySetItem(key, raw);
  mirrorToAppState(key, raw);
}

export function mirrorAllToAppState(): number {
  const keys: string[] = [];
  try {
    for (let index = 0; index < localStorage.length; index++) {
      const key = localStorage.key(index);
      if (key !== null && isMirroredKey(key)) keys.push(key);
    }
  } catch {
    return 0;
  }
  let mirrored = 0;
  for (const key of keys) {
    const raw = localStorage.getItem(key);
    if (raw === null) continue;
    mirrorToAppState(key, raw);
    mirrored++;
  }
  return mirrored;
}
