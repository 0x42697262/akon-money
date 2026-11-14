// Minimal in-memory localStorage for the node test environment. Install once
// per test file (the stores and useLocalStorageRef reference the bare
// `localStorage` global).

export interface LocalStorageMock {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
  clear(): void;
  key(index: number): string | null;
  readonly length: number;
  /** Test hook: raw view of what's stored. */
  dump(): Record<string, string>;
  /** Test hook: make every setItem throw (quota / disabled storage). */
  failWrites: boolean;
}

export function installLocalStorage(): LocalStorageMock {
  const map = new Map<string, string>();
  const mock: LocalStorageMock = {
    failWrites: false,
    getItem: (key) => map.get(key) ?? null,
    setItem(key, value) {
      if (this.failWrites) throw new Error("QuotaExceededError");
      map.set(key, String(value));
    },
    removeItem: (key) => void map.delete(key),
    clear: () => map.clear(),
    key: (index) => [...map.keys()][index] ?? null,
    get length() {
      return map.size;
    },
    dump: () => Object.fromEntries(map),
  };
  (globalThis as { localStorage?: unknown }).localStorage = mock;
  return mock;
}
