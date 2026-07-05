import { createApp } from "vue";
import { Quasar } from "quasar";

// Quasar styles + Material icon font.
// We use the precompiled CSS (no Sass toolchain needed). Swap to
// `quasar/src/css/index.sass` + a variables file if you want custom theming.
import "@quasar/extras/material-icons/material-icons.css";
import "quasar/dist/quasar.css";

import App from "./App.vue";

createApp(App)
  .use(Quasar, {
    plugins: {}, // register Quasar plugins here later (Notify, Dialog, Loading, …)
  })
  .mount("#app");
