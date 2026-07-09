import { defineConfig } from "vitest/config";

// The analytics engines (`src/lib/analytics.ts`, `src/lib/extended-metrics.ts`)
// are pure TypeScript — no Vue, Quasar, or Tauri at runtime — so tests run in a
// plain Node environment with no framework plugins. Keeping this config separate
// from vite.config.ts avoids loading the Quasar/Vue transforms just to test math.
export default defineConfig({
  test: {
    environment: "node",
    include: ["src/**/*.test.ts"],
  },
});
