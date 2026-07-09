// History's filter/search/sort/page state, hoisted to module scope so it
// survives navigating away from and back to the History screen (the component
// unmounts on route change; these refs live for the app's lifetime).
import { computed, ref } from "vue";
import type { ExpenseRecord, Sort } from "./api";
import { localDateKey } from "./analytics";

const defaultSort: Sort = "newest";

export const search = ref<string | null>("");
export const sort = ref<Sort>(defaultSort);
export const tagFilter = ref<number[] | null>([]);
export const fromDate = ref("");
export const toDate = ref("");
export const showFilters = ref(false);
export const page = ref(1); // q-pagination is 1-based

// Last window scroll offset on History, saved on leave and restored after the
// list reloads on return. Module-scoped because the component unmounts on every
// route change, so a component-local value would always be reset to 0.
export const scrollY = ref(0);

// HistoryMonth drill position (which week/day), stashed only when leaving to edit
// a transaction so returning lands back on the same day. Cleared on any other
// exit, so freshly opening a month always starts at the weeks overview.
export const historyMonthDrill = ref<{ month: string; week: string | null; day: string | null }>({
  month: "",
  week: null,
  day: null,
});

export const selectedTagIds = computed(() => tagFilter.value ?? []);

export function resetHistoryFilters(): void {
  search.value = "";
  sort.value = defaultSort;
  tagFilter.value = [];
  fromDate.value = "";
  toDate.value = "";
  page.value = 1;
}

export function matchesHistoryFilters(expense: ExpenseRecord): boolean {
  const query = (search.value ?? "").trim().toLowerCase();
  if (query) {
    const matchesNote = expense.notes.toLowerCase().includes(query);
    const matchesTag = expense.tags.some((tag) =>
      tag.name.toLowerCase().includes(query)
    );
    if (!matchesNote && !matchesTag) return false;
  }

  const tags = selectedTagIds.value;
  if (tags.length && !expense.tags.some((tag) => tags.includes(tag.id))) return false;

  const date = localDateKey(expense.spent_at);
  return (
    (!fromDate.value || date >= fromDate.value) &&
    (!toDate.value || date <= toDate.value)
  );
}
