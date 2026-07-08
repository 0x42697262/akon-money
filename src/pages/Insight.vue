<script setup lang="ts">
// Drill-down breakdowns behind the Dashboard cards. One page, four kinds:
//   /insight/tier?label=Large      transactions inside one spending tier
//   /insight/days                  spending days ranked, expandable to txns
//   /insight/transactions          biggest individual transactions
//   /insight/category?name=Rent    one tag: monthly chart + stats + txns
// All kinds inherit the Dashboard's date range via ?from/&to.

import { computed, onMounted, ref } from "vue";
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
} from "../lib/analytics";
import { records, ensureLoaded } from "../lib/expenses-store";
import type { ExpenseRecord } from "../lib/api";
import { notify } from "../lib/notify";
import ExpenseItem from "../components/ExpenseItem.vue";
import "../lib/charts";

const route = useRoute();
const router = useRouter();
const $q = useQuasar();

const LIST_CAP = 200;

onMounted(() => {
  void ensureLoaded().catch((e) => {
    if (records.value.length === 0)
      notify($q, { type: "negative", message: String(e) });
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
    default:
      return "Breakdown";
  }
});

const amountOf = (e: ExpenseRecord): number => e.amount_minor / 10 ** e.currency_exponent;
/** Even split of an expense across its tags — matches the analytics engine. */
const shareOf = (e: ExpenseRecord): number => amountOf(e) / (e.tags.length || 1);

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
const catGrowth = computed(
  () => report.value.growth.find((g) => g.name === categoryName.value) ?? null
);
const catData = computed<ChartData<"bar">>(() => ({
  labels: catSeries.value.months.map((m) => {
    const [y, mm] = m.split("-").map(Number);
    const short = new Date(y, mm - 1, 1).toLocaleDateString(undefined, { month: "short" });
    return mm === 1 ? `${short} '${String(y).slice(2)}` : short;
  }),
  datasets: [
    {
      label: categoryName.value,
      data: catSeries.value.values,
      backgroundColor: catColor.value,
      borderRadius: 3,
    },
  ],
}));
const catOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  scales: { x: { grid: { display: false } } },
  plugins: { legend: { display: false } },
  animation: false,
};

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
    const share = shareOf(e);
    for (const t of e.tags) {
      if (t.category !== categoryName.value) continue;
      const m = map.get(t.name) ?? { name: t.name, total: 0, count: 0, color: t.color, is_transfer: t.is_transfer };
      m.total += share;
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

// ── dow (day of week) ──────────────────────────────────────────────────────
const rankedWeekdays = computed(() =>
  [...report.value.dayOfWeek].filter((b) => b.count > 0).sort((a, b) => b.total - a.total)
);
function weekdayTxns(name: string): ExpenseRecord[] {
  return clipped.value
    .filter((e) => weekdayOf(localDateKey(e.spent_at)) === name)
    .sort((a, b) => amountOf(b) - amountOf(a));
}

// ── months ─────────────────────────────────────────────────────────────────
const rankedMonths = computed(() =>
  [...report.value.monthly].sort((a, b) => b.key.localeCompare(a.key))
);
function monthTxns(key: string): ExpenseRecord[] {
  return clipped.value
    .filter((e) => localDateKey(e.spent_at).slice(0, 7) === key)
    .sort((a, b) => amountOf(b) - amountOf(a));
}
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
          />
        </div>
        <div v-if="superTxns.length > LIST_CAP" class="text-caption text-grey-6 text-center q-mb-md">
          Showing the {{ LIST_CAP }} most recent of {{ superTxns.length }} transactions.
        </div>
      </template>
    </template>

    <!-- day of week -->
    <template v-else-if="kind === 'dow'">
      <div v-if="rankedWeekdays.length === 0" class="card q-pa-lg text-center text-grey-6">
        No spending in this range.
      </div>
      <q-list v-else class="card q-mb-md" separator>
        <q-expansion-item
          v-for="(b, i) in rankedWeekdays"
          :key="b.key"
          :model-value="openKey === b.key"
          @update:model-value="(v: boolean) => (openKey = v ? b.key : null)"
        >
          <template #header>
            <q-item-section avatar>
              <div class="day-rank">#{{ i + 1 }}</div>
            </q-item-section>
            <q-item-section>
              <q-item-label>{{ b.key }}</q-item-label>
              <q-item-label caption>{{ b.count }} txn(s) · avg {{ money(b.avg_per_tx) }}</q-item-label>
            </q-item-section>
            <q-item-section side>
              <span class="day-total">{{ money(b.total) }}</span>
            </q-item-section>
          </template>
          <div v-if="openKey === b.key" class="day-body">
            <ExpenseItem
              v-for="(e, j) in weekdayTxns(b.key).slice(0, LIST_CAP)"
              :key="e.id"
              :expense="e"
              :show-menu="false"
              :divided="j > 0"
            />
          </div>
        </q-expansion-item>
      </q-list>
    </template>

    <!-- monthly -->
    <template v-else-if="kind === 'months'">
      <div v-if="rankedMonths.length === 0" class="card q-pa-lg text-center text-grey-6">
        No spending in this range.
      </div>
      <q-list v-else class="card q-mb-md" separator>
        <q-expansion-item
          v-for="b in rankedMonths"
          :key="b.key"
          :model-value="openKey === b.key"
          @update:model-value="(v: boolean) => (openKey = v ? b.key : null)"
        >
          <template #header>
            <q-item-section>
              <q-item-label>{{ monthTitle(b.key) }}</q-item-label>
              <q-item-label caption>{{ b.count }} txn(s) · {{ b.active_days }} active day(s)</q-item-label>
            </q-item-section>
            <q-item-section side>
              <span class="day-total">{{ money(b.total) }}</span>
            </q-item-section>
          </template>
          <div v-if="openKey === b.key" class="day-body">
            <ExpenseItem
              v-for="(e, j) in monthTxns(b.key).slice(0, LIST_CAP)"
              :key="e.id"
              :expense="e"
              :show-menu="false"
              :divided="j > 0"
            />
          </div>
        </q-expansion-item>
      </q-list>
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
          <div class="stat-value">{{ money(catSeries.total) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Txns</div>
          <div class="stat-value">{{ catSeries.txnCount }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Presence</div>
          <div class="stat-value">{{ pct(catSeries.presence_pct, 0) }}</div>
        </div>
        <div class="stat-cell">
          <div class="metric-label">Volatility</div>
          <div class="stat-value">CV {{ catSeries.cv_all_months.toFixed(2) }}</div>
        </div>
      </div>

      <div class="card q-pa-md q-mb-sm">
        <div class="metric-label q-mb-sm">Monthly spend</div>
        <div class="chart-box"><Bar :data="catData" :options="catOptions" /></div>
      </div>

      <div class="card q-pa-md q-mb-sm">
        <div class="rank-line">
          <span>Avg per active month</span>
          <span class="rank-strong">{{ money(catSeries.monthly_avg_active) }}</span>
        </div>
        <div v-if="catGrowth" class="rank-line">
          <span>First-half vs second-half</span>
          <span class="rank-strong">
            {{ money(catGrowth.first_half_avg) }} → {{ money(catGrowth.second_half_avg) }}
          </span>
        </div>
        <div v-if="catGrowth" class="rank-line">
          <span>Growth</span>
          <span class="rank-strong">
            {{ catGrowth.growth_pct === null ? "New" : `${catGrowth.growth_pct >= 0 ? "+" : ""}${catGrowth.growth_pct.toFixed(1)}%` }}
          </span>
        </div>
        <div v-if="catGrowth" class="rank-line">
          <span>Trend per month</span>
          <span class="rank-strong">{{ money(catGrowth.slope_per_month) }}/mo</span>
        </div>
      </div>

      <div v-if="catTxns.length === 0" class="card q-pa-lg text-center text-grey-6">
        No transactions with this tag in the range.
      </div>
      <template v-else>
        <div class="metric-label q-mb-xs q-ml-xs">Transactions</div>
        <div class="card q-mb-md">
          <ExpenseItem
            v-for="(e, i) in catTxns.slice(0, LIST_CAP)"
            :key="e.id"
            :expense="e"
            :show-menu="false"
            :divided="i > 0"
          />
        </div>
        <div v-if="catTxns.length > LIST_CAP" class="text-caption text-grey-6 text-center q-mb-md">
          Showing the {{ LIST_CAP }} most recent of {{ catTxns.length }} transactions.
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
