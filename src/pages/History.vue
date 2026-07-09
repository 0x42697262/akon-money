<script setup lang="ts">
import { ref, computed, watch, onMounted, nextTick } from "vue";
import { useRouter } from "vue-router";
import { useQuasar } from "quasar";
import { api, type ExpenseRecord, type Tag } from "../lib/api";
import { showTransactionIds } from "../lib/settings";
import ExpenseItem from "../components/ExpenseItem.vue";
import DateRangeField from "../components/DateRangeField.vue";
import { notify } from "../lib/notify";
import { invalidate } from "../lib/expenses-store";
// Filter/search/sort/page state lives at module scope so it persists when you
// leave History and come back.
import {
  search,
  sort,
  tagFilter,
  fromDate,
  toDate,
  showFilters,
  page,
  selectedTagIds,
  resetHistoryFilters,
} from "../lib/history-filter";

const router = useRouter();
const $q = useQuasar();

const pageSize = 20;
const total = ref(0);
const items = ref<ExpenseRecord[]>([]);
const allTags = ref<Tag[]>([]);

const sortOptions = [
  { label: "Newest", value: "newest" },
  { label: "Oldest", value: "oldest" },
  { label: "Highest amount", value: "highest_amount" },
  { label: "Lowest amount", value: "lowest_amount" },
];

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / pageSize)));
const tagOptions = computed(() =>
  allTags.value.map((t) => ({ label: t.name, value: t.id }))
);

// The list is grouped into month sections only when it's in chronological order
// (Newest/Oldest); amount sorts stay a single flat list so months don't fragment.
const isChrono = computed(() => sort.value === "newest" || sort.value === "oldest");

function monthKey(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`;
}
const currentMonthKey = monthKey(new Date());

interface MonthGroup {
  key: string;
  label: string;
  isCurrent: boolean;
  items: ExpenseRecord[];
}

const groups = computed<MonthGroup[]>(() => {
  if (!isChrono.value) {
    return items.value.length
      ? [{ key: "all", label: "", isCurrent: false, items: items.value }]
      : [];
  }
  const out: MonthGroup[] = [];
  for (const e of items.value) {
    const d = new Date(e.spent_at);
    const key = monthKey(d);
    let g = out[out.length - 1];
    if (!g || g.key !== key) {
      g = {
        key,
        label: d.toLocaleDateString(undefined, { month: "long", year: "numeric" }),
        isCurrent: key === currentMonthKey,
        items: [],
      };
      out.push(g);
    }
    g.items.push(e);
  }
  return out;
});

let searchTimer: ReturnType<typeof setTimeout> | undefined;
let resettingFilters = false;
let restoreScrollY: number | null = null;

async function load(): Promise<void> {
  try {
    const res = await api.listExpenses({
      search: (search.value ?? "").trim() || null,
      tag_ids: selectedTagIds.value,
      from: fromDate.value || null,
      to: toDate.value || null,
      sort: sort.value,
      page: page.value - 1,
      page_size: pageSize,
    });
    items.value = res.items;
    total.value = res.total;
  } catch (e) {
    notify($q,{ type: "negative", message: String(e) });
  }
}

function goPage(p: number): void {
  page.value = p;
  // Pagination is in-page (no route change), so scrollBehavior doesn't fire —
  // jump back to the top so the new page starts at the first row.
  window.scrollTo({ top: 0 });
  load();
}

// Tapping the current page number (or a "…" gap) opens a go-to-page prompt —
// q-pagination has no built-in way to reach the pages its ellipsis collapses.
function promptPage(): void {
  $q.dialog({
    title: "Go to page",
    message: `Enter a page between 1 and ${pageCount.value}.`,
    prompt: { model: String(page.value), type: "number" },
    cancel: true,
  }).onOk((v: string) => {
    const p = Math.round(Number(v));
    if (Number.isFinite(p) && p >= 1) goPage(Math.min(pageCount.value, p));
  });
}

// q-pagination gives no per-button hooks, so catch clicks on the wrapper: the
// active page button (its label equals the current page) and the "…" gap
// buttons both open the prompt. Other numbers keep their normal behavior.
function onPaginationClick(ev: Event): void {
  const btn = (ev.target as HTMLElement).closest("button");
  const label = btn?.textContent?.trim();
  if (label === String(page.value) || label === "…") {
    ev.preventDefault();
    ev.stopPropagation();
    promptPage();
  }
}

function edit(e: ExpenseRecord): void {
  restoreScrollY = window.scrollY;
  router.push({ path: `/expense/${e.id}/edit`, query: { returnTo: "history" } });
}

// A month header drills into that month (weeks → days → transactions).
function openMonth(key: string): void {
  router.push(`/history/${key}`);
}

function toggleFilters(): void {
  showFilters.value = !showFilters.value;
  if (showFilters.value) return;

  resettingFilters = true;
  clearTimeout(searchTimer);
  resetHistoryFilters();
  void nextTick(() => {
    resettingFilters = false;
    load();
  });
}

function confirmDelete(e: ExpenseRecord): void {
  $q.dialog({
    title: "Delete expense",
    message: `Delete this ${e.amount_display} expense? This can't be undone.`,
    cancel: true,
    ok: { label: "Delete", color: "negative" },
  }).onOk(async () => {
    try {
      await api.deleteExpense(e.id);
      invalidate();
      notify($q,{ type: "positive", message: "Deleted" });
      if (items.value.length === 1 && page.value > 1) goPage(page.value - 1);
      else load();
    } catch (err) {
      notify($q,{ type: "negative", message: String(err) });
    }
  });
}

watch([sort, tagFilter, fromDate, toDate], () => {
  if (resettingFilters) return;
  page.value = 1;
  load();
});
watch(search, () => {
  clearTimeout(searchTimer);
  if (resettingFilters) return;
  searchTimer = setTimeout(() => {
    page.value = 1;
    load();
  }, 250);
});

onMounted(async () => {
  try {
    allTags.value = await api.listTags();
  } catch {
    /* non-fatal */
  }
  await load();
  if (restoreScrollY !== null) {
    const y = restoreScrollY;
    restoreScrollY = null;
    await nextTick();
    window.requestAnimationFrame(() => window.scrollTo({ top: y }));
  }
});
</script>

<template>
  <q-page class="q-pa-md">
    <div class="row items-center q-mb-sm">
      <div class="text-h5">History</div>
      <q-space />
      <q-btn
        flat
        round
        dense
        :icon="showFilters ? 'filter_list_off' : 'filter_list'"
        @click="toggleFilters"
      />
    </div>

    <q-input
      v-model="search"
      dense
      outlined
      clearable
      placeholder="Search note, tag…"
      class="q-mb-sm"
    >
      <template #prepend><q-icon name="search" /></template>
    </q-input>

    <div v-if="showFilters" class="card q-pa-md q-mb-sm">
      <q-select v-model="sort" :options="sortOptions" emit-value map-options label="Sort by" dense outlined />
      <q-select
        v-model="tagFilter"
        :options="tagOptions"
        emit-value
        map-options
        multiple
        label="Filter by tags"
        dense
        outlined
        options-dense
        clearable
        class="q-mt-md"
        behavior="menu"
        popup-content-style="max-height: 45vh"
      >
        <!-- Collapse the selection to a single "N selected" line so many tags
             don't grow the filter card vertically. behavior=menu + capped popup
             keeps the dropdown from going fullscreen (and closes on outside tap). -->
        <template #selected>
          <span v-if="selectedTagIds.length" class="text-grey-8">
            {{ selectedTagIds.length }} tag(s) selected
          </span>
        </template>
        <template #option="scope">
          <q-item v-bind="scope.itemProps">
            <q-item-section side>
              <q-checkbox :model-value="scope.selected" @update:model-value="scope.toggleOption(scope.opt)" dense />
            </q-item-section>
            <q-item-section>{{ scope.opt.label }}</q-item-section>
          </q-item>
        </template>
      </q-select>
      <DateRangeField
        v-model:from="fromDate"
        v-model:to="toDate"
        label="Date range"
        class="q-mt-md"
      />
    </div>

    <div class="text-caption text-grey-6 q-mb-xs">{{ total }} expense(s)</div>

    <template v-if="items.length">
      <div v-for="g in groups" :key="g.key">
        <div
          v-if="g.label"
          class="month-head tappable"
          :class="{ 'month-head-current': g.isCurrent }"
          role="button"
          @click="openMonth(g.key)"
        >
          <span>{{ g.label }}</span>
          <span v-if="g.isCurrent" class="month-now">This month</span>
          <q-space />
          <q-icon name="chevron_right" size="16px" />
        </div>
        <div class="card q-mb-md">
          <ExpenseItem
            v-for="(e, i) in g.items"
            :key="e.id"
            :expense="e"
            :divided="i > 0"
            :show-id="showTransactionIds"
            @edit="edit"
            @delete="confirmDelete"
          />
        </div>
      </div>
    </template>

    <div v-else class="card q-pa-lg text-center text-grey-6">
      No expenses yet. Tap <q-icon name="add_circle" /> to add one.
    </div>

    <div
      v-if="pageCount > 1"
      class="row justify-center q-mt-md history-pagination"
      @click.capture="onPaginationClick"
    >
      <q-pagination
        :model-value="page"
        :max="pageCount"
        :max-pages="7"
        boundary-numbers
        @update:model-value="goPage"
      />
    </div>
  </q-page>
</template>

<style scoped>
.month-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  font-weight: 700;
  color: #8e8e93;
  text-transform: uppercase;
  letter-spacing: 0.5px;
  margin: 4px 2px 6px;
}
.month-head-current {
  color: #2b6ff0;
}
.month-head.tappable {
  cursor: pointer;
}
/* The "…" gap buttons ship disabled; re-enable pointer events so tapping one
   reaches the wrapper's capture handler and opens the go-to-page prompt. */
.history-pagination :deep(.q-btn.disabled) {
  pointer-events: auto !important;
  cursor: pointer;
}
.month-now {
  font-size: 10px;
  font-weight: 700;
  color: #fff;
  background: #2b6ff0;
  border-radius: 999px;
  padding: 2px 8px;
  letter-spacing: 0.3px;
}
</style>
