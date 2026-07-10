// A ref persisted to localStorage: read once at creation, written on every
// change. Replaces the hand-rolled try/catch-load + watch-save pairs.

import { ref, watch, type Ref } from "vue";

export interface StorageCodec<T> {
  /** Parse the raw stored string; return undefined to fall back to the default. */
  read: (raw: string) => T | undefined;
  write: (value: T) => string;
}

function jsonCodec<T>(validate?: (v: unknown) => boolean): StorageCodec<T> {
  return {
    read: (raw) => {
      try {
        const parsed = JSON.parse(raw) as unknown;
        if (validate && !validate(parsed)) return undefined;
        return parsed as T;
      } catch {
        return undefined;
      }
    },
    write: (value) => JSON.stringify(value),
  };
}

/** "1"/"0" booleans (the app's historical settings format — do not change). */
export const boolCodec: StorageCodec<boolean> = {
  read: (raw) => raw === "1",
  write: (value) => (value ? "1" : "0"),
};

/**
 * Persisted ref. JSON by default; pass a codec for non-JSON formats, or a
 * validate predicate to reject malformed stored JSON. Storage failures are
 * swallowed (best-effort persistence).
 */
export function useLocalStorageRef<T>(
  key: string,
  defaultValue: T,
  options: { codec?: StorageCodec<T>; validate?: (v: unknown) => boolean } = {}
): Ref<T> {
  const codec = options.codec ?? jsonCodec<T>(options.validate);

  let initial = defaultValue;
  try {
    const raw = localStorage.getItem(key);
    if (raw !== null) {
      const parsed = codec.read(raw);
      if (parsed !== undefined) initial = parsed;
    }
  } catch {
    /* storage disabled — keep the default */
  }

  const value = ref(initial) as Ref<T>;
  watch(
    value,
    (v) => {
      try {
        localStorage.setItem(key, codec.write(v));
      } catch {
        /* storage full or disabled — best-effort */
      }
    },
    { deep: true }
  );
  return value;
}
