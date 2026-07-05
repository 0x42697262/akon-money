import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";
import { quasar, transformAssetUrls } from "@quasar/vite-plugin";

// @ts-expect-error process is a nodejs global
const host = process.env.TAURI_DEV_HOST;

// https://vite.dev/config/
export default defineConfig(async () => ({
  plugins: [
    // `transformAssetUrls` lets Quasar components resolve their asset URLs
    // (icons, images) through Vite. It must be passed to @vitejs/plugin-vue.
    vue({ template: { transformAssetUrls } }),
    // The Quasar plugin auto-imports Quasar components/directives and treeshakes.
    // No `sassVariables` here: we import the precompiled `quasar/dist/quasar.css`
    // in main.ts, so there's no Sass toolchain to configure for the smoke test.
    // When you want to theme via Sass variables later, set `sassVariables` and
    // add a `src/quasar-variables.sass` file.
    quasar({}),
  ],

  // Vite options tailored for Tauri development and only applied in `tauri dev` or `tauri build`
  //
  // 1. prevent Vite from obscuring rust errors
  clearScreen: false,
  // 2. tauri expects a fixed port, fail if that port is not available
  server: {
    port: 1420,
    strictPort: true,
    host: host || false,
    hmr: host
      ? {
          protocol: "ws",
          host,
          port: 1421,
        }
      : undefined,
    watch: {
      // 3. tell Vite to ignore watching `src-tauri`
      ignored: ["**/src-tauri/**"],
    },
  },
}));
