import { ref, watch } from "vue";

// Advanced-mode toggle, persisted locally. Simple mode is the default.
const KEY = "akon.advancedMode";

export const advancedMode = ref(localStorage.getItem(KEY) === "1");

watch(advancedMode, (v) => localStorage.setItem(KEY, v ? "1" : "0"));
