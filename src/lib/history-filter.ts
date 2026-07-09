// History's filter/search/sort/page state, hoisted to module scope so it
// survives navigating away from and back to the History screen (the component
// unmounts on route change; these refs live for the app's lifetime).
import { ref } from "vue";
import type { Sort } from "./api";

export const search = ref("");
export const sort = ref<Sort>("newest");
export const tagFilter = ref<number[]>([]);
export const fromDate = ref("");
export const toDate = ref("");
export const showFilters = ref(false);
export const page = ref(1); // q-pagination is 1-based
