<script setup lang="ts">
// Drill into one month: weeks → days → a day's transactions. Same card UI as
// History. Levels 0 (weeks) and 1 (days) are the SAME grouped-header render
// driven by one generic `group()`; only the leaf (a day) lists transactions.
import { computed, ref, onMounted } from "vue";
import { useRoute, useRouter, onBeforeRouteLeave } from "vue-router";
import { useQuasar } from "quasar";
import { storeToRefs } from "pinia";
import { api, type ExpenseRecord } from "../lib/api";
import { isSpendingExpense, localDateKey } from "../lib/analytics";
import { money } from "../lib/format";
import ExpenseItem from "../components/ExpenseItem.vue";
import { notify } from "../lib/notify";
import { errorMessage } from "../lib/errors";
import { useExpensesStore } from "../stores/expenses";
import { useHistoryFilterStore } from "../stores/history-filter";
import { useSettingsStore } from "../stores/settings";

const route = useRoute();
const router = useRouter();
const $q = useQuasar();

const expensesStore = useExpensesStore();
const { records } = storeToRefs(expensesStore);
const { ensureLoaded, invalidate } = expensesStore;
const { showTransactionIds } = storeToRefs(useSettingsStore());
const historyFilter = useHistoryFilterStore();
const { historyMonthDrill } = storeToRefs(historyFilter);
const { matches: matchesHistoryFilters } = historyFilter;

const monthParam = computed(() => String(route.params.month ?? "")); // YYYY-MM

// Drill state: pick a week, then a day within it.
const selWeek = ref<string | null>(null); // Monday key, YYYY-MM-DD
const selDay = ref<string | null>(null); // YYYY-MM-DD

onMounted(() => {
  // Restore the drill position only when returning to the same month after an
  // edit (see onBeforeRouteLeave); a fresh open starts at the weeks overview.
  if (historyMonthDrill.value.month === monthParam.value) {
    selWeek.value = historyMonthDrill.value.week;
    selDay.value = historyMonthDrill.value.day;
  }
  void ensureLoaded().catch((e) => {
    if (records.value.length === 0) notify($q, { type: "negative", message: errorMessage(e) });
  });
});

// Stash the drill only when leaving to the expense editor; clear it otherwise.
onBeforeRouteLeave((to) => {
  historyMonthDrill.value = to.path.startsWith("/expense/")
    ? { month: monthParam.value, week: selWeek.value, day: selDay.value }
    : { month: "", week: null, day: null };
});

const amountOf = (e: ExpenseRecord): number => e.amount_minor / 10 ** e.currency_exponent;
const pad = (n: number): string => String(n).padStart(2, "0");
// Spending total for a set of expenses, ignoring transfer-only ones.
const spendingTotal = (exps: ExpenseRecord[]): number =>
  exps.reduce((s, e) => (isSpendingExpense(e) ? s + amountOf(e) : s), 0);

function fmt(dateKey: string, opts: Intl.DateTimeFormatOptions): string {
  const [y, m, d] = dateKey.split("-").map(Number);
  return new Date(y, m - 1, d).toLocaleDateString(undefined, opts);
}
// Monday (ISO week start) of a YYYY-MM-DD, computed in UTC so DST never shifts it.
function mondayKey(dateKey: string): string {
  const [y, m, d] = dateKey.split("-").map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d));
  dt.setUTCDate(dt.getUTCDate() - ((dt.getUTCDay() + 6) % 7));
  return `${dt.getUTCFullYear()}-${pad(dt.getUTCMonth() + 1)}-${pad(dt.getUTCDate())}`;
}
function addDays(dateKey: string, n: number): string {
  const [y, m, d] = dateKey.split("-").map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d));
  dt.setUTCDate(dt.getUTCDate() + n);
  return `${dt.getUTCFullYear()}-${pad(dt.getUTCMonth() + 1)}-${pad(dt.getUTCDate())}`;
}
const weekSpan = (mk: string): string =>
  `${fmt(mk, { month: "short", day: "numeric" })} – ${fmt(addDays(mk, 6), { month: "short", day: "numeric" })}`;

const monthTitle = computed(() => fmt(`${monthParam.value}-01`, { month: "long", year: "numeric" }));

function compareByDateThenIdDesc(a: ExpenseRecord, b: ExpenseRecord): number {
  return localDateKey(b.spent_at).localeCompare(localDateKey(a.spent_at)) || b.id - a.id;
}

// The month's expenses, newest date first; same-day rows use transaction ID descending.
const monthExpenses = computed<ExpenseRecord[]>(() =>
  records.value
    .filter(matchesHistoryFilters)
    .filter((e) => localDateKey(e.spent_at).slice(0, 7) === monthParam.value)
    .sort(compareByDateThenIdDesc)
);

interface Group {
  key: string;
  label: string;
  total: number;
  count: number;
}
// Group expenses by a date-derived key, newest key first, with a header label.
// `total` is spending only (ignored transfer-only expenses don't count), while
// `count` is every transaction — matching the History screen's month totals.
function group(exps: ExpenseRecord[], keyOf: (dk: string) => string, labelOf: (k: string) => string): Group[] {
  const map = new Map<string, { total: number; count: number }>();
  for (const e of exps) {
    const k = keyOf(localDateKey(e.spent_at));
    const g = map.get(k) ?? { total: 0, count: 0 };
    if (isSpendingExpense(e)) g.total += amountOf(e);
    g.count += 1;
    map.set(k, g);
  }
  return [...map.entries()]
    .sort((a, b) => b[0].localeCompare(a[0]))
    .map(([key, g]) => ({ key, label: labelOf(key), total: g.total, count: g.count }));
}

const weekGroups = computed<Group[]>(() => group(monthExpenses.value, mondayKey, weekSpan));
const weekExpenses = computed<ExpenseRecord[]>(() =>
  selWeek.value ? monthExpenses.value.filter((e) => mondayKey(localDateKey(e.spent_at)) === selWeek.value) : []
);
const dayGroups = computed<Group[]>(() =>
  group(weekExpenses.value, (dk) => dk, (dk) => fmt(dk, { weekday: "long", month: "short", day: "numeric" }))
);
const dayExpenses = computed<ExpenseRecord[]>(() =>
  selDay.value ? monthExpenses.value.filter((e) => localDateKey(e.spent_at) === selDay.value) : []
);

// Level chooses which groups render and what a tap does — one shared list.
const level = computed(() => (selDay.value ? 2 : selWeek.value ? 1 : 0));
const currentGroups = computed<Group[]>(() => (level.value === 0 ? weekGroups.value : dayGroups.value));
function pickGroup(key: string): void {
  if (level.value === 0) selWeek.value = key;
  else if (level.value === 1) selDay.value = key;
}

// Total + count for whatever level is on screen: month → week → day.
const currentExpenses = computed<ExpenseRecord[]>(() =>
  level.value === 2 ? dayExpenses.value : level.value === 1 ? weekExpenses.value : monthExpenses.value
);
const currentTotal = computed(() => spendingTotal(currentExpenses.value));
const totalLabel = computed(() => (level.value === 2 ? "Day total" : level.value === 1 ? "Week total" : "Month total"));

function goBack(): void {
  if (selDay.value) selDay.value = null;
  else if (selWeek.value) selWeek.value = null;
  else if (window.history.length > 1) router.back();
  else router.push("/history");
}

function edit(e: ExpenseRecord): void {
  // returnTo=history makes the editor's Save go back here rather than to /history.
  router.push({ path: `/expense/${e.id}/edit`, query: { returnTo: "history" } });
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
      await ensureLoaded();
      notify($q, { type: "positive", message: "Deleted" });
      // Drop back up a level if the day/week we're viewing is now empty.
      if (selDay.value && dayExpenses.value.length === 0) selDay.value = null;
      if (selWeek.value && weekExpenses.value.length === 0) selWeek.value = null;
    } catch (err) {
      notify($q, { type: "negative", message: String(err) });
    }
  });
}
</script>

<template>
  <q-page class="q-pa-md">
    <div class="row items-center q-mb-xs">
      <q-btn flat round dense icon="arrow_back" aria-label="Back" class="q-mr-sm" @click="goBack" />
      <div class="text-h5">{{ monthTitle }}</div>
    </div>

    <!-- breadcrumb: each level up is tappable -->
    <div class="text-caption text-grey-6 q-mb-md q-ml-xs breadcrumb">
      <span class="crumb" @click="selWeek = null; selDay = null">{{ monthTitle }}</span>
      <template v-if="selWeek">
        <span class="sep">›</span>
        <span class="crumb" @click="selDay = null">{{ weekSpan(selWeek) }}</span>
      </template>
      <template v-if="selDay">
        <span class="sep">›</span>
        <span>{{ fmt(selDay, { weekday: "short", month: "short", day: "numeric" }) }}</span>
      </template>
    </div>

    <div v-if="monthExpenses.length" class="card q-pa-md q-mb-sm month-summary">
      <div>
        <div class="metric-label">{{ totalLabel }}</div>
        <div class="summary-value">{{ money(currentTotal) }}</div>
      </div>
      <div class="text-caption text-grey-6">{{ currentExpenses.length }} transaction(s)</div>
    </div>

    <div v-if="monthExpenses.length === 0" class="card q-pa-lg text-center text-grey-6">
      No expenses this month.
    </div>

    <!-- levels 0 & 1: grouped headers (weeks, then days) -->
    <div v-else-if="level < 2" class="card q-mb-md">
      <div
        v-for="(g, i) in currentGroups"
        :key="g.key"
        class="grp-row"
        :class="{ 'grp-sep': i > 0 }"
        role="button"
        @click="pickGroup(g.key)"
      >
        <div class="grp-main">
          <span class="grp-label">{{ g.label }}</span>
          <span class="grp-total">{{ money(g.total) }}</span>
          <q-icon name="chevron_right" size="18px" class="grp-chev" />
        </div>
        <div class="grp-sub">{{ g.count }} transaction(s)</div>
      </div>
    </div>

    <!-- level 2: the day's transactions -->
    <div v-else class="card q-mb-md">
      <ExpenseItem
        v-for="(e, i) in dayExpenses"
        :key="e.id"
        :expense="e"
        :show-id="showTransactionIds"
        :divided="i > 0"
        @edit="edit"
        @delete="confirmDelete"
      />
    </div>
  </q-page>
</template>

<style scoped>
.month-summary {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 8px;
}
.summary-value {
  font-size: 1.4rem;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.breadcrumb .crumb {
  color: #2b6ff0;
  cursor: pointer;
}
.breadcrumb .sep {
  margin: 0 6px;
  color: #8e8e93;
}
.grp-row {
  padding: 10px 12px;
  cursor: pointer;
}
.grp-sep {
  border-top: 1px solid rgba(0, 0, 0, 0.06);
}
.grp-main {
  display: flex;
  align-items: center;
  gap: 8px;
}
.grp-label {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 600;
}
.grp-total {
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.grp-chev {
  color: #8e8e93;
  flex: none;
}
.grp-sub {
  font-size: 12px;
  color: #8e8e93;
  margin-top: 2px;
}
</style>
