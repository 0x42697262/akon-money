import { createApp } from "vue";
import { Quasar } from "quasar";

import "@quasar/extras/material-icons/material-icons.css";
import "quasar/dist/quasar.css";
import "./styles.css";

import App from "./App.vue";
import { router } from "./router";

createApp(App)
  .use(Quasar, { plugins: {} })
  .use(router)
  .mount("#app");
