// History's filter/search/sort/page state. A store (not component state) so it
// survives navigating away from and back to the History screen — the component
// unmounts on route change.

import { defineStore } from "pinia";
import { computed, ref } from "vue";
import type { ExpenseRecord, Sort } from "../lib/api";
import { localDateKey } from "../lib/analytics";
import { emptyTri, triMatches, type TriFilter } from "../lib/tri-filter";

const defaultSort: Sort = "newest";

export const useHistoryFilterStore = defineStore("history-filter", () => {
  const search = ref<string | null>("");
  const sort = ref<Sort>(defaultSort);
  // Tri-state tag filter: include-listed tags narrow the list, exclude-listed
  // tags drop any row carrying them (see lib/tri-filter). cycleTri always
  // reassigns this ref, so watchers on it fire.
  const tagTri = ref<TriFilter<number>>(emptyTri());
  const fromDate = ref("");
  const toDate = ref("");
  const showFilters = ref(false);
  const page = ref(1); // q-pagination is 1-based

  // Last window scroll offset on History, saved on leave and restored after
  // the list reloads on return.
  const scrollY = ref(0);

  // HistoryMonth drill position (which week/day), stashed only when leaving to
  // edit a transaction so returning lands back on the same day. Cleared on any
  // other exit, so freshly opening a month always starts at the weeks overview.
  const historyMonthDrill = ref<{ month: string; week: string | null; day: string | null }>({
    month: "",
    week: null,
    day: null,
  });

  const selectedTagIds = computed(() => tagTri.value.include);
  const excludedTagIds = computed(() => tagTri.value.exclude);

  function reset(): void {
    search.value = "";
    sort.value = defaultSort;
    tagTri.value = emptyTri();
    fromDate.value = "";
    toDate.value = "";
    page.value = 1;
  }

  function matches(expense: ExpenseRecord): boolean {
    const query = (search.value ?? "").trim().toLowerCase();
    if (query) {
      const matchesNote = expense.notes.toLowerCase().includes(query);
      const matchesTag = expense.tags.some((tag) =>
        tag.name.toLowerCase().includes(query)
      );
      if (!matchesNote && !matchesTag) return false;
    }

    if (!triMatches(tagTri.value, expense.tags.map((tag) => tag.id))) return false;

    const date = localDateKey(expense.spent_at);
    return (
      (!fromDate.value || date >= fromDate.value) &&
      (!toDate.value || date <= toDate.value)
    );
  }

  return {
    search,
    sort,
    tagTri,
    fromDate,
    toDate,
    showFilters,
    page,
    scrollY,
    historyMonthDrill,
    selectedTagIds,
    excludedTagIds,
    reset,
    matches,
  };
});
