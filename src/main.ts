import { createApp } from "vue";
import { createPinia } from "pinia";
import { Quasar, Notify, Dialog } from "quasar";

import "@quasar/extras/material-icons/material-icons.css";
import "quasar/dist/quasar.css";
import "./styles.css";

import App from "./App.vue";
import { mirrorAllToAppState } from "./lib/app-state";
import { debugErrorKind, debugLog } from "./lib/debug-log";
import { isHandledRouterError, router } from "./router";

const app = createApp(App);
app.use(createPinia());
app.use(Quasar, { plugins: { Notify, Dialog } });
app.use(router);

app.config.errorHandler = (error) => {
  debugLog("ERROR", "frontend", "vue_error", {
    route: String(router.currentRoute.value.name ?? "unknown"),
    error_kind: debugErrorKind(error),
  });
};

window.addEventListener("unhandledrejection", (event) => {
  if (isHandledRouterError(event.reason)) return;
  debugLog("ERROR", "frontend", "unhandled_rejection", {
    route: String(router.currentRoute.value.name ?? "unknown"),
    error_kind: debugErrorKind(event.reason),
  });
});

// Toasts auto-dismiss and carry a close button so a tap clears them.
Notify.setDefaults({
  position: "top",
  timeout: 2500,
  actions: [{ icon: "close", color: "white", round: true, dense: true }],
});

mirrorAllToAppState();

app.mount("#app");
