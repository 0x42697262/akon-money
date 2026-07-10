import { createApp } from "vue";
import { createPinia } from "pinia";
import { Quasar, Notify, Dialog } from "quasar";

import "@quasar/extras/material-icons/material-icons.css";
import "quasar/dist/quasar.css";
import "./styles.css";

import App from "./App.vue";
import { router } from "./router";

const app = createApp(App);
app.use(createPinia());
app.use(Quasar, { plugins: { Notify, Dialog } });
app.use(router);

// Toasts auto-dismiss and carry a close button so a tap clears them.
Notify.setDefaults({
  position: "top",
  timeout: 2500,
  actions: [{ icon: "close", color: "white", round: true, dense: true }],
});

app.mount("#app");
