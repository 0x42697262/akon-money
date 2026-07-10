<script setup lang="ts">
// Drill-down breakdowns behind the Dashboard cards. One page, several kinds:
//   /insight/tier?label=Large      transactions inside one spending tier
//   /insight/days                  spending days ranked, expandable to txns
//   /insight/transactions          biggest individual transactions
//   /insight/category?name=Rent    one tag: monthly chart + stats + txns
//   /insight/month?dim=tag&name=X  one month's full breakdown, tap to switch
// All kinds inherit the Dashboard's date range via ?from/&to.

import { computed, onMounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { Bar } from "vue-chartjs";
import type { ChartData, ChartOptions } from "chart.js";
import { useQuasar } from "quasar";
import {
  analyze,
  categorySeries,
  filterByDateRange,
  localDateKey,
  SPENDING_TIERS,
  UNCATEGORIZED,
  type CategoryTotal,
} from "../lib/analytics";
import { cv, linearSlope, mean, sum } from "../lib/stats";
import { records, ensureLoaded } from "../lib/expenses-store";
import type { ExpenseRecord } from "../lib/api";
import { notify } from "../lib/notify";
import { errorMessage } from "../lib/errors";
import ExpenseItem from "../components/ExpenseItem.vue";
import FilterBar from "../components/FilterBar.vue";
import "../lib/charts";

const route = useRoute();
const router = useRouter();
const $q = useQuasar();

const LIST_CAP = 200;

onMounted(() => {
  void ensureLoaded().catch((e) => {
    if (records.value.length === 0)
      notify($q, { type: "negative", message: errorMessage(e) });
  });
});

function goBack(): void {
  if (window.history.length > 1) router.back();
  else router.push("/dashboard");
}

// Only the expanded row renders its transactions — keeps thousands of rows out
// of the DOM in the day/weekday/month lists.
const openKey = ref<string | null>(null);

const kind = computed(() => String(route.params.kind ?? ""));
const from = computed(() => String(route.query.from ?? ""));
const to = computed(() => String(route.query.to ?? ""));
const tierLabel = computed(() => String(route.query.label ?? ""));
const categoryName = computed(() => String(route.query.name ?? ""));
// `month` kind: whether the stacked series are super-categories or tags.
const dim = computed(() => (String(route.query.dim ?? "tag") === "category" ? "category" : "tag"));
// `month` kind: the highlighted series, mutable by tapping the bar/legend
// (kept local so switching doesn't spam the browser history).
const monthSel = ref(String(route.query.name ?? ""));
watch(() => route.query.name, (n) => (monthSel.value = String(n ?? "")));

function toInsight(k: string, extra: Record<string, string> = {}): void {
  router.push({ path: `/insight/${k}`, query: { from: from.value, to: to.value, ...extra } });
}

const clipped = computed(() => filterByDateRange(records.value, from.value, to.value));
const report = computed(() => analyze(clipped.value));

// ── Formatting ─────────────────────────────────────────────────────────────
const money = (n: number): string => `₱${Math.round(n).toLocaleString("en-US")}`;
const pct = (n: number, digits = 1): string => `${n.toFixed(digits)}%`;

function fullDate(iso: string): string {
  const [y, m, d] = iso.split("-").map(Number);
  return new Date(y, m - 1, d).toLocaleDateString(undefined, {
    weekday: "short",
    month: "short",
    day: "numeric",
    year: "numeric",
  });
}

const rangeSub = computed(() => {
  const pts = report.value.dailyPoints;
  if (pts.length === 0) return "No data in this range";
  return `${fullDate(pts[0].date)} – ${fullDate(pts[pts.length - 1].date)}`;
});

const title = computed(() => {
  switch (kind.value) {
    case "tier":
      return `${tierLabel.value} transactions`;
    case "days":
      return "Top spending days";
    case "transactions":
      return "Biggest transactions";
    case "category":
      return categoryName.value;
    case "super":
      return categoryName.value;
    case "dow":
      return "Spending by day of week";
    case "months":
      return "Monthly spending";
    case "month":
      return monthTitle(from.value.slice(0, 7));
    case "other":
      return dim.value === "category" ? "All categories" : "All tags";
    default:
      return "Breakdown";
  }
});

const amountOf = (e: ExpenseRecord): number => e.amount_minor / 10 ** e.currency_exponent;

const WEEKDAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];
function weekdayOf(dateKey: string): string {
  const [y, m, d] = dateKey.split("-").map(Number);
  return WEEKDAYS[(new Date(Date.UTC(y, m - 1, d)).getUTCDay() + 6) % 7];
}
function monthTitle(key: string): string {
  const [y, m] = key.split("-").map(Number);
  return new Date(y, m - 1, 1).toLocaleDateString(undefined, { month: "long", year: "numeric" });
}

// ── tier ───────────────────────────────────────────────────────────────────
const tierMatches = computed<ExpenseRecord[]>(() => {
  const idx = SPENDING_TIERS.findIndex((t) => t.label === tierLabel.value);
  if (idx === -1) return [];
  const min = idx === 0 ? -Infinity : SPENDING_TIERS[idx - 1].max; // exclusive
  const max = SPENDING_TIERS[idx].max; // inclusive
  return clipped.value
    .filter((e) => amountOf(e) > min && amountOf(e) <= max)
    .sort((a, b) => amountOf(b) - amountOf(a));
});
const tierStats = computed(() => {
  const total = tierMatches.value.reduce((s, e) => s + amountOf(e), 0);
  const grand = report.value.baseline.total_outflows;
  return {
    count: tierMatches.value.length,
    total,
    avg: tierMatches.value.length ? total / tierMatches.value.length : 0,
    share: grand ? (total / grand) * 100 : 0,
  };
});

// ── days ───────────────────────────────────────────────────────────────────
const rankedDays = computed(() =>
  [...report.value.daily].sort((a, b) => b.total - a.total).slice(0, 100)
);
function dayTxns(dateKey: string): ExpenseRecord[] {
  return clipped.value
    .filter((e) => localDateKey(e.spent_at) === dateKey)
    .sort((a, b) => amountOf(b) - amountOf(a));
}

// ── transactions ───────────────────────────────────────────────────────────
const biggestTxns = computed(() =>
  [...clipped.value].sort((a, b) => amountOf(b) - amountOf(a)).slice(0, 100)
);

// ── category (single tag) ──────────────────────────────────────────────────
const catSeries = computed(() => categorySeries(clipped.value, categoryName.value));
const catTxns = computed(() =>
  clipped.value
    .filter((e) => e.tags.some((t) => t.name === categoryName.value))
    .sort((a, b) => b.spent_at.localeCompare(a.spent_at))
);
const catColor = computed(
  () =>
    catTxns.value[0]?.tags.find((t) => t.name === categoryName.value)?.color ?? "#2B6FF0"
);
// Monthly bar for this tag; tap bars to filter the list to those months.
const catMonthPick = ref<string[]>([]);
const catBuckets = computed(() =>
  catSeries.value.months.map((m, i) => ({
    key: m,
    label: monthShort(m),
    total: catSeries.value.values[i],
    color: catColor.value,
  }))
);
const catFilteredTxns = computed<ExpenseRecord[]>(() => {
  const sel = new Set(catMonthPick.value);
  return sel.size
    ? catTxns.value.filter((e) => sel.has(localDateKey(e.spent_at).slice(0, 7)))
    : catTxns.value;
});

// The monthly series restricted to the tapped bars (all months when none are
// picked). Every summary below is derived from this so the stats track the bar
// selection exactly like the transaction list does.
const catViewMonths = computed<{ months: string[]; values: number[] }>(() => {
  const sel = new Set(catMonthPick.value);
  if (sel.size === 0) return { months: catSeries.value.months, values: catSeries.value.values };
  const months: string[] = [];
  const values: number[] = [];
  catSeries.value.months.forEach((m, i) => {
    if (sel.has(m)) {
      months.push(m);
      values.push(catSeries.value.values[i]);
    }
  });
  return { months, values };
});
const catSummary = computed(() => {
  const { months, values } = catViewMonths.value;
  const active = values.filter((v) => v > 0);
  const mid = Math.floor(values.length / 2);
  const firstHalf = mean(values.slice(0, mid));
  const secondHalf = mean(values.slice(mid));
  return {
    total: sum(values),
    txnCount: catFilteredTxns.value.length,
    presence_pct: months.length ? (active.length / months.length) * 100 : 0,
    cv_all_months: cv(values),
    monthly_avg_active: mean(active),
    first_half_avg: firstHalf,
    second_half_avg: secondHalf,
    growth_pct: firstHalf === 0 ? null : ((secondHalf - firstHalf) / firstHalf) * 100,
    slope_per_month: linearSlope(values),
    monthCount: months.length,
  };
});

// ── super (a super-category from the donut) ────────────────────────────────
interface MemberTag {
  name: string;
  total: number;
  count: number;
  color: string;
  is_transfer: boolean;
}
const memberTags = computed<MemberTag[]>(() => {
  const map = new Map<string, MemberTag>();
  for (const e of clipped.value) {
    const amt = amountOf(e); // tags are labels — full amount, no split
    for (const t of e.tags) {
      if (t.category !== categoryName.value) continue;
      const m = map.get(t.name) ?? { name: t.name, total: 0, count: 0, color: t.color, is_transfer: t.is_transfer };
      m.total += amt;
      m.count += 1;
      map.set(t.name, m);
    }
  }
  return [...map.values()].sort((a, b) => b.total - a.total);
});
const superTxns = computed(() =>
  clipped.value
    .filter((e) => e.tags.some((t) => t.category === categoryName.value))
    .sort((a, b) => b.spent_at.localeCompare(a.spent_at))
);
const superStats = computed(() => {
  const total = memberTags.value.reduce((s, m) => s + m.total, 0);
  const grand = report.value.baseline.total_outflows;
  return { total, share: grand ? (total / grand) * 100 : 0, txns: superTxns.value.length, tags: memberTags.value.length };
});

// ── dow (day of week): bar of weekday totals; tap bars to filter the list ───
const dowPick = ref<string[]>([]);
const dowBuckets = computed(() =>
  report.value.dayOfWeek.map((b) => ({ key: b.key, label: b.key.slice(0, 3), total: b.total }))
);
const dowFilteredTxns = computed<ExpenseRecord[]>(() => {
  const sel = new Set(dowPick.value);
  const base = sel.size
    ? clipped.value.filter((e) => sel.has(weekdayOf(localDateKey(e.spent_at))))
    : clipped.value;
  return [...base].sort((a, b) => b.spent_at.localeCompare(a.spent_at));
});
const dowStats = computed(() => {
  const txns = dowFilteredTxns.value;
  const total = txns.reduce((s, e) => s + amountOf(e), 0);
  const days = new Set(txns.map((e) => localDateKey(e.spent_at))).size;
  return {
    total,
    count: txns.length,
    avg: txns.length ? total / txns.length : 0,
    perDay: days ? total / days : 0,
  };
});

// ── months: bar of monthly totals; tap bars to filter the list ──────────────
const monthPick = ref<string[]>([]);
function monthShort(key: string): string {
  const [y, m] = key.split("-").map(Number);
  const short = new Date(y, m - 1, 1).toLocaleDateString(undefined, { month: "short" });
  return m === 1 ? `${short} '${String(y).slice(2)}` : short;
}
const monthBuckets = computed(() =>
  report.value.monthly.map((b) => ({ key: b.key, label: monthShort(b.key), total: b.total }))
);
const monthFilteredTxns = computed<ExpenseRecord[]>(() => {
  const sel = new Set(monthPick.value);
  const base = sel.size
    ? clipped.value.filter((e) => sel.has(localDateKey(e.spent_at).slice(0, 7)))
    : clipped.value;
  return [...base].sort((a, b) => b.spent_at.localeCompare(a.spent_at));
});
const monthStats = computed(() => {
  const txns = monthFilteredTxns.value;
  const total = txns.reduce((s, e) => s + amountOf(e), 0);
  const months = new Set(txns.map((e) => localDateKey(e.spent_at).slice(0, 7))).size;
  return {
    total,
    count: txns.length,
    avg: txns.length ? total / txns.length : 0,
    perMonth: months ? total / months : 0,
  };
});

// ── month (one month's full breakdown, highlighted + switchable) ────────────
// Every series in the clipped (single) month, largest first. In Category mode
// series are super-categories; in Tags mode they're individual tags. Untagged
// spend is folded back in as "Uncategorized" so this bar equals the whole
// month bar the user tapped on the Dashboard (categoryTotals drops it).
const monthSeries = computed<CategoryTotal[]>(() => {
  const base = dim.value === "category" ? report.value.superCategories : report.value.categories;
  const untagged = clipped.value.filter((e) => e.tags.length === 0);
  if (untagged.length === 0) return base;
  const total = untagged.reduce((s, e) => s + amountOf(e), 0);
  const row: CategoryTotal = {
    name: UNCATEGORIZED,
    total,
    count: untagged.length,
    pct_of_total: 0,
    avg_per_tx: total / untagged.length,
    color: "#8E8E93",
  };
  return [...base, row].sort((a, b) => b.total - a.total);
});
const monthGrand = computed(() => monthSeries.value.reduce((s, r) => s + r.total, 0));
const monthSelRow = computed(() => monthSeries.value.find((r) => r.name === monthSel.value) ?? null);

/** Real color for the highlighted series, a faded wash for the rest. */
function muted(hex: string): string {
  return /^#[0-9a-fA-F]{6}$/.test(hex) ? `${hex}3D` : "rgba(142,142,147,0.24)";
}
// One stacked bar: each series is a dataset with a single value so tapping a
// segment maps cleanly to datasetIndex → monthSeries[i].
const monthBarData = computed<ChartData<"bar">>(() => ({
  labels: [monthTitle(from.value.slice(0, 7))],
  datasets: monthSeries.value.map((r) => ({
    label: r.name,
    data: [r.total],
    backgroundColor: r.name === monthSel.value ? r.color : muted(r.color),
    borderColor: "#ffffff",
    borderWidth: 1,
  })),
}));
function selectSeries(datasetIndex: number): void {
  const name = monthSeries.value[datasetIndex]?.name;
  if (name) monthSel.value = name;
}
const monthBarOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { stacked: true, grid: { display: false } }, y: { stacked: true } },
  plugins: { legend: { display: false } },
  onClick(event, _elements, chart) {
    if (!event.native) return;
    const hit = chart.getElementsAtEventForMode(event.native, "nearest", { intersect: true }, false);
    if (hit.length > 0) selectSeries(hit[0].datasetIndex);
  },
  onHover(event, _elements, chart) {
    const native = event.native;
    if (!(native?.target instanceof HTMLElement)) return;
    const hit = chart.getElementsAtEventForMode(native, "nearest", { intersect: true }, false);
    native.target.style.cursor = hit.length > 0 ? "pointer" : "default";
  },
};
// ── other (every category/tag folded into the donut's "Other" slice) ────────
const otherSeries = computed<CategoryTotal[]>(() =>
  dim.value === "category" ? report.value.superCategories : report.value.categories
);
const otherGrand = computed(() => otherSeries.value.reduce((s, r) => s + r.total, 0));

// Transactions for the highlighted series only.
const monthSelTxns = computed<ExpenseRecord[]>(() =>
  clipped.value
    .filter((e) =>
      monthSel.value === UNCATEGORIZED
        ? e.tags.length === 0
        : e.tags.some((t) => (dim.value === "category" ? t.category : t.name) === monthSel.value)
    )
    .sort((a, b) => b.spent_at.localeCompare(a.spent_at))
);
</script>

<template>
  <q-page class="q-pa-md">
    <div class="row items-center q-mb-xs">
      <q-btn flat round dense icon="arrow_back" aria-label="Back" class="q-mr-sm" @click="goBack" />
      <div class="text-h5 title-text">{{ title }}</div>
    </div>
    <div class="text-caption text-grey-6 q-mb-md q-ml-xs">{{ rangeSub }}</div>

    <!-- tier -->
    <template v-if="kind === 'tier'">
      <div class="card q-pa-md q-mb-sm stat-row">
        <div class="stat-cell">
          <div class="metric-label">Count</div>
          <div class="stat-value">{{ tierStats.count }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Total</div>
          <div class="stat-value">{{ money(tierStats.total) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Avg</div>
          <div class="stat-value">{{ money(tierStats.avg) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Share</div>
          <div class="stat-value">{{ pct(tierStats.share, 0) }}</div>
        </div>
      </div>
      <div v-if="tierMatches.length === 0" class="card q-pa-lg text-center text-grey-6">
        No transactions in this tier.
      </div>
      <div v-else class="card q-mb-md">
        <ExpenseItem
          v-for="(e, i) in tierMatches.slice(0, LIST_CAP)"
          :key="e.id"
          :expense="e"
          :show-menu="false"
          :divided="i > 0"
        />
      </div>
      <div v-if="tierMatches.length > LIST_CAP" class="text-caption text-grey-6 text-center q-mb-md">
        Showing the {{ LIST_CAP }} largest of {{ tierMatches.length }} transactions.
      </div>
    </template>

    <!-- days -->
    <template v-else-if="kind === 'days'">
      <div v-if="rankedDays.length === 0" class="card q-pa-lg text-center text-grey-6">
        No spending days in this range.
      </div>
      <q-list v-else class="card q-mb-md" separator>
        <q-expansion-item
          v-for="(d, i) in rankedDays"
          :key="d.key"
          :model-value="openKey === d.key"
          @update:model-value="(v: boolean) => (openKey = v ? d.key : null)"
        >
          <template #header>
            <q-item-section avatar>
              <div class="day-rank">#{{ i + 1 }}</div>
            </q-item-section>
            <q-item-section>
              <q-item-label>{{ fullDate(d.key) }}</q-item-label>
              <q-item-label caption>{{ d.count }} transaction(s)</q-item-label>
            </q-item-section>
            <q-item-section side>
              <span class="day-total">{{ money(d.total) }}</span>
            </q-item-section>
          </template>
          <div v-if="openKey === d.key" class="day-body">
            <ExpenseItem
              v-for="(e, j) in dayTxns(d.key)"
              :key="e.id"
              :expense="e"
              :show-menu="false"
              :divided="j > 0"
            />
          </div>
        </q-expansion-item>
      </q-list>
    </template>

    <!-- super-category (from the donut in Category mode) -->
    <template v-else-if="kind === 'super'">
      <div class="card q-pa-md q-mb-sm stat-row">
        <div class="stat-cell">
          <div class="metric-label">Total</div>
          <div class="stat-value">{{ money(superStats.total) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Share</div>
          <div class="stat-value">{{ pct(superStats.share, 0) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Tags</div>
          <div class="stat-value">{{ superStats.tags }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Txns</div>
          <div class="stat-value">{{ superStats.txns }}</div>
        </div>
      </div>

      <div v-if="memberTags.length" class="card q-pa-md q-mb-sm">
        <div class="metric-label q-mb-sm">Tags in this category</div>
        <div
          v-for="m in memberTags"
          :key="m.name"
          class="rank-row tappable"
          role="button"
          @click="toInsight('category', { name: m.name })"
        >
          <span class="rank-name">
            <span class="dot" :style="{ background: m.color }"></span>{{ m.name }}
            <q-icon v-if="m.is_transfer" name="swap_horiz" size="14px" class="xfer" />
          </span>
          <span class="rank-mid">{{ m.count }}</span>
          <span class="rank-val">{{ money(m.total) }}</span>
          <q-icon name="chevron_right" size="16px" class="row-chevron" />
        </div>
      </div>

      <div v-if="superTxns.length === 0" class="card q-pa-lg text-center text-grey-6">
        No transactions in this category.
      </div>
      <template v-else>
        <div class="metric-label q-mb-xs q-ml-xs">Transactions</div>
        <div class="card q-mb-md">
          <ExpenseItem
            v-for="(e, i) in superTxns.slice(0, LIST_CAP)"
            :key="e.id"
            :expense="e"
            :show-menu="false"
            :divided="i > 0"
            :focus="{ dim: 'category', name: categoryName }"
          />
        </div>
        <div v-if="superTxns.length > LIST_CAP" class="text-caption text-grey-6 text-center q-mb-md">
          Showing the {{ LIST_CAP }} most recent of {{ superTxns.length }} transactions.
        </div>
      </template>
    </template>

    <!-- day of week: bar + list filtered by the tapped weekday -->
    <template v-else-if="kind === 'dow'">
      <div class="card q-pa-md q-mb-sm">
        <FilterBar v-model="dowPick" :buckets="dowBuckets" />
        <div class="text-caption text-grey-6 q-mt-xs">
          {{ dowPick.length ? `${dowPick.length} weekday(s) selected · tap to toggle` : "Tap bars to filter by weekday (multiple allowed)" }}
        </div>
      </div>
      <div class="card q-pa-md q-mb-sm stat-row">
        <div class="stat-cell">
          <div class="metric-label">Total</div>
          <div class="stat-value">{{ money(dowStats.total) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Txns</div>
          <div class="stat-value">{{ dowStats.count }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Avg/txn</div>
          <div class="stat-value">{{ money(dowStats.avg) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Per day</div>
          <div class="stat-value">{{ money(dowStats.perDay) }}</div>
        </div>
      </div>
      <div v-if="dowFilteredTxns.length === 0" class="card q-pa-lg text-center text-grey-6">
        No spending in this range.
      </div>
      <template v-else>
        <div class="card q-mb-md">
          <ExpenseItem
            v-for="(e, i) in dowFilteredTxns.slice(0, LIST_CAP)"
            :key="e.id"
            :expense="e"
            :show-menu="false"
            :divided="i > 0"
          />
        </div>
        <div v-if="dowFilteredTxns.length > LIST_CAP" class="text-caption text-grey-6 text-center q-mb-md">
          Showing the {{ LIST_CAP }} most recent of {{ dowFilteredTxns.length }} transactions.
        </div>
      </template>
    </template>

    <!-- monthly: bar + list filtered by the tapped month -->
    <template v-else-if="kind === 'months'">
      <div class="card q-pa-md q-mb-sm">
        <FilterBar v-model="monthPick" :buckets="monthBuckets" />
        <div class="text-caption text-grey-6 q-mt-xs">
          {{ monthPick.length ? `${monthPick.length} month(s) selected · tap to toggle` : "Tap bars to filter by month (multiple allowed)" }}
        </div>
      </div>
      <div class="card q-pa-md q-mb-sm stat-row">
        <div class="stat-cell">
          <div class="metric-label">Total</div>
          <div class="stat-value">{{ money(monthStats.total) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Txns</div>
          <div class="stat-value">{{ monthStats.count }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Avg/txn</div>
          <div class="stat-value">{{ money(monthStats.avg) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Per month</div>
          <div class="stat-value">{{ money(monthStats.perMonth) }}</div>
        </div>
      </div>
      <div v-if="monthFilteredTxns.length === 0" class="card q-pa-lg text-center text-grey-6">
        No spending in this range.
      </div>
      <template v-else>
        <div class="card q-mb-md">
          <ExpenseItem
            v-for="(e, i) in monthFilteredTxns.slice(0, LIST_CAP)"
            :key="e.id"
            :expense="e"
            :show-menu="false"
            :divided="i > 0"
          />
        </div>
        <div v-if="monthFilteredTxns.length > LIST_CAP" class="text-caption text-grey-6 text-center q-mb-md">
          Showing the {{ LIST_CAP }} most recent of {{ monthFilteredTxns.length }} transactions.
        </div>
      </template>
    </template>

    <!-- month (full breakdown for one month, highlight + tap to switch) -->
    <template v-else-if="kind === 'month'">
      <div v-if="monthSeries.length === 0" class="card q-pa-lg text-center text-grey-6">
        No spending in this month.
      </div>
      <template v-else>
        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Month total {{ money(monthGrand) }}</div>
          <div class="chart-box"><Bar :data="monthBarData" :options="monthBarOptions" /></div>
          <div class="text-caption text-grey-6 q-mt-xs">Tap a segment to switch {{ dim === "category" ? "category" : "tag" }}</div>
          <div class="month-legend q-mt-sm">
            <div
              v-for="r in monthSeries"
              :key="r.name"
              class="rank-row tappable"
              :class="{ 'sel-row': r.name === monthSel }"
              role="button"
              @click="monthSel = r.name"
            >
              <span class="rank-name"><span class="dot" :style="{ background: r.color }"></span>{{ r.name }}</span>
              <span class="rank-mid">{{ monthGrand ? pct((r.total / monthGrand) * 100, 0) : "0%" }}</span>
              <span class="rank-val">{{ money(r.total) }}</span>
            </div>
          </div>
        </div>

        <div class="card q-pa-md q-mb-xs stat-row">
          <div class="stat-cell">
            <div class="metric-label">Selected</div>
            <div class="stat-value ellipsis">{{ monthSel }}</div>
          </div>
          <div class="stat-cell">
            <div class="metric-label">Total</div>
            <div class="stat-value">{{ money(monthSelRow?.total ?? 0) }}</div>
          </div>
          <div class="stat-cell">
            <div class="metric-label">Share</div>
            <div class="stat-value">{{ monthGrand ? pct(((monthSelRow?.total ?? 0) / monthGrand) * 100, 0) : "0%" }}</div>
          </div>
          <div class="stat-cell">
            <div class="metric-label">Txns</div>
            <div class="stat-value">{{ monthSelTxns.length }}</div>
          </div>
        </div>

        <div v-if="monthSelTxns.length === 0" class="card q-pa-lg text-center text-grey-6">
          No transactions for this {{ dim === "category" ? "category" : "tag" }} this month.
        </div>
        <div v-else class="card q-mb-md">
          <ExpenseItem
            v-for="(e, i) in monthSelTxns.slice(0, LIST_CAP)"
            :key="e.id"
            :expense="e"
            :show-menu="false"
            :divided="i > 0"
            :focus="{ dim, name: monthSel }"
          />
        </div>
        <div v-if="monthSelTxns.length > LIST_CAP" class="text-caption text-grey-6 text-center q-mb-md">
          Showing the {{ LIST_CAP }} most recent of {{ monthSelTxns.length }} transactions.
        </div>
      </template>
    </template>

    <!-- other (full category/tag list behind the donut's "Other" slice) -->
    <template v-else-if="kind === 'other'">
      <div v-if="otherSeries.length === 0" class="card q-pa-lg text-center text-grey-6">
        No spending in this range.
      </div>
      <div v-else class="card q-pa-md q-mb-md">
        <div
          v-for="r in otherSeries"
          :key="r.name"
          class="rank-row tappable"
          role="button"
          @click="toInsight(dim === 'category' ? 'super' : 'category', { name: r.name })"
        >
          <span class="rank-name"><span class="dot" :style="{ background: r.color }"></span>{{ r.name }}</span>
          <span class="rank-mid">{{ otherGrand ? pct((r.total / otherGrand) * 100, 0) : "0%" }}</span>
          <span class="rank-val">{{ money(r.total) }}</span>
          <q-icon name="chevron_right" size="16px" class="row-chevron" />
        </div>
      </div>
    </template>

    <!-- transactions -->
    <template v-else-if="kind === 'transactions'">
      <div v-if="biggestTxns.length === 0" class="card q-pa-lg text-center text-grey-6">
        No transactions in this range.
      </div>
      <div v-else class="card q-mb-md">
        <ExpenseItem
          v-for="(e, i) in biggestTxns"
          :key="e.id"
          :expense="e"
          :show-menu="false"
          :divided="i > 0"
        />
      </div>
    </template>

    <!-- category / tag -->
    <template v-else-if="kind === 'category'">
      <div class="card q-pa-md q-mb-sm stat-row">
        <div class="stat-cell">
          <div class="metric-label">Total</div>
          <div class="stat-value">{{ money(catSummary.total) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Txns</div>
          <div class="stat-value">{{ catSummary.txnCount }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Presence</div>
          <div class="stat-value">{{ pct(catSummary.presence_pct, 0) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Volatility</div>
          <div class="stat-value">CV {{ catSummary.cv_all_months.toFixed(2) }}</div>
        </div>
      </div>

      <div class="card q-pa-md q-mb-sm">
        <div class="metric-label q-mb-sm">Monthly spend</div>
        <FilterBar v-model="catMonthPick" :buckets="catBuckets" :accent="catColor" />
        <div class="text-caption text-grey-6 q-mt-xs">
          {{ catMonthPick.length ? `${catMonthPick.length} month(s) selected · tap to toggle` : "Tap bars to filter by month (multiple allowed)" }}
        </div>
      </div>

      <div class="card q-pa-md q-mb-sm">
        <div class="rank-line">
          <span>Avg per active month</span>
          <span class="rank-strong">{{ money(catSummary.monthly_avg_active) }}</span>
        </div>
        <div v-if="catSummary.monthCount >= 2" class="rank-line">
          <span>First-half vs second-half</span>
          <span class="rank-strong">
            {{ money(catSummary.first_half_avg) }} → {{ money(catSummary.second_half_avg) }}
          </span>
        </div>
        <div v-if="catSummary.monthCount >= 2" class="rank-line">
          <span>Growth</span>
          <span class="rank-strong">
            {{ catSummary.growth_pct === null ? "New" : `${catSummary.growth_pct >= 0 ? "+" : ""}${catSummary.growth_pct.toFixed(1)}%` }}
          </span>
        </div>
        <div v-if="catSummary.monthCount >= 2" class="rank-line">
          <span>Trend per month</span>
          <span class="rank-strong">{{ money(catSummary.slope_per_month) }}/mo</span>
        </div>
      </div>

      <div v-if="catFilteredTxns.length === 0" class="card q-pa-lg text-center text-grey-6">
        No transactions with this tag in the range.
      </div>
      <template v-else>
        <div class="metric-label q-mb-xs q-ml-xs">Transactions</div>
        <div class="card q-mb-md">
          <ExpenseItem
            v-for="(e, i) in catFilteredTxns.slice(0, LIST_CAP)"
            :key="e.id"
            :expense="e"
            :show-menu="false"
            :divided="i > 0"
            :focus="{ dim: 'tag', name: categoryName }"
          />
        </div>
        <div v-if="catFilteredTxns.length > LIST_CAP" class="text-caption text-grey-6 text-center q-mb-md">
          Showing the {{ LIST_CAP }} most recent of {{ catFilteredTxns.length }} transactions.
        </div>
      </template>
    </template>

    <div v-else class="card q-pa-lg text-center text-grey-6">Unknown breakdown.</div>
  </q-page>
</template>

<style scoped>
.title-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stat-row {
  display: flex;
  justify-content: space-between;
  gap: 4px;
}
.stat-cell {
  flex: 1;
  text-align: center;
}
.stat-value {
  font-size: 0.9rem;
  font-weight: 700;
}
.chart-box {
  position: relative;
  height: 200px;
}
.day-rank {
  font-size: 12px;
  font-weight: 700;
  color: #8e8e93;
  font-variant-numeric: tabular-nums;
}
.day-total {
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: #1c1c1e;
}
.day-body {
  background: rgba(0, 0, 0, 0.02);
  padding: 0 4px;
}
.rank-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 5px 0;
  font-size: 13px;
  border-top: 1px solid rgba(0, 0, 0, 0.05);
}
.rank-line:first-of-type {
  border-top: none;
}
.rank-strong {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.tappable {
  cursor: pointer;
}
.rank-row {
  display: flex;
  align-items: center;
  padding: 6px 0;
  font-size: 13px;
  border-top: 1px solid rgba(0, 0, 0, 0.05);
}
.rank-row:first-of-type {
  border-top: none;
}
.sel-row {
  background: rgba(43, 111, 240, 0.08);
  border-radius: 6px;
  font-weight: 600;
}
.sel-row .rank-name {
  font-weight: 600;
}
.rank-name {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #1c1c1e;
}
.rank-mid {
  color: #8e8e93;
  flex: 0 0 auto;
  margin-left: auto;
  margin-right: 16px;
  font-variant-numeric: tabular-nums;
}
.rank-val {
  flex: 0 0 auto;
  padding-left: 8px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.row-chevron {
  color: #8e8e93;
  flex: none;
  margin-left: 6px;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
}
.xfer {
  color: #5856d6;
  flex: none;
}
</style>
