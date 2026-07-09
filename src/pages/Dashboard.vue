<script setup lang="ts">
import { ref, computed, onMounted, watch } from "vue";
import { useRouter } from "vue-router";
import { Line, Doughnut, Bar } from "vue-chartjs";
import type { ChartData, ChartOptions } from "chart.js";
import { useQuasar } from "quasar";
import {
  analyze,
  filterByDateRange,
  lifestyleInflation,
  OTHER_SERIES,
  type Gap,
} from "../lib/analytics";
import { extendedMetrics, type MetricLinkInsight } from "../lib/extended-metrics";
import { records, loading, ensureLoaded } from "../lib/expenses-store";
import { notify } from "../lib/notify";
import DateRangeField from "../components/DateRangeField.vue";
import "../lib/charts";

const $q = useQuasar();
const router = useRouter();

onMounted(() => {
  void ensureLoaded().catch((e) => {
    if (records.value.length === 0)
      notify($q, { type: "negative", message: String(e) });
  });
});

// ── Date-range filter (scopes every metric and chart below it) ────────────
const FILTER_KEY = "akon-money:dashboard:filter:v1";

type RangePreset =
  | "all"
  | "this_month"
  | "last_30d"
  | "last_90d"
  | "this_year"
  | "last_year"
  | "custom";

const rangeOptions: { label: string; value: RangePreset }[] = [
  { label: "All time", value: "all" },
  { label: "This month", value: "this_month" },
  { label: "Last 30 days", value: "last_30d" },
  { label: "Last 90 days", value: "last_90d" },
  { label: "This year", value: "this_year" },
  { label: "Last year", value: "last_year" },
  { label: "Custom range", value: "custom" },
];

const rangePreset = ref<RangePreset>("all");
const customFrom = ref("");
const customTo = ref("");
const groupBy = ref<"category" | "tag">("category");

try {
  const saved = JSON.parse(localStorage.getItem(FILTER_KEY) || "{}");
  if (rangeOptions.some((o) => o.value === saved.preset)) rangePreset.value = saved.preset;
  customFrom.value = saved.from ?? "";
  customTo.value = saved.to ?? "";
  if (saved.groupBy === "tag" || saved.groupBy === "category") groupBy.value = saved.groupBy;
} catch {
  /* corrupted filter state — fall back to defaults */
}
watch([rangePreset, customFrom, customTo, groupBy], () => {
  localStorage.setItem(
    FILTER_KEY,
    JSON.stringify({
      preset: rangePreset.value,
      from: customFrom.value,
      to: customTo.value,
      groupBy: groupBy.value,
    })
  );
});

function isoDay(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

/** Resolve the preset to inclusive YYYY-MM-DD bounds ("" = open-ended). */
const resolvedRange = computed<{ from: string; to: string }>(() => {
  const now = new Date();
  const daysAgo = (n: number) => {
    const d = new Date(now);
    d.setDate(d.getDate() - n);
    return isoDay(d);
  };
  switch (rangePreset.value) {
    case "this_month":
      return { from: isoDay(new Date(now.getFullYear(), now.getMonth(), 1)), to: "" };
    case "last_30d":
      return { from: daysAgo(29), to: "" };
    case "last_90d":
      return { from: daysAgo(89), to: "" };
    case "this_year":
      return { from: `${now.getFullYear()}-01-01`, to: "" };
    case "last_year":
      return { from: `${now.getFullYear() - 1}-01-01`, to: `${now.getFullYear() - 1}-12-31` };
    case "custom":
      return { from: customFrom.value, to: customTo.value };
    default:
      return { from: "", to: "" };
  }
});

const clipped = computed(() =>
  filterByDateRange(records.value, resolvedRange.value.from, resolvedRange.value.to)
);

// ── Derived analytics (over the selected range only) ──────────────────────
const report = computed(() => analyze(clipped.value));
const extendedReport = computed(() => extendedMetrics(clipped.value));
const smartInsights = computed(() => extendedReport.value.insights);
const hasData = computed(() => report.value.baseline.num_transactions > 0);

/** First/last analyzed dates, always with the year — kills "which year is this?". */
const rangeLabel = computed(() => {
  const pts = report.value.dailyPoints;
  if (pts.length === 0) return "No data in this range";
  return `${fullDate(pts[0].date)} – ${fullDate(pts[pts.length - 1].date)}`;
});
const spansYears = computed(() => {
  const pts = report.value.dailyPoints;
  return pts.length > 0 && pts[0].date.slice(0, 4) !== pts[pts.length - 1].date.slice(0, 4);
});

// ── Formatters ─────────────────────────────────────────────────────────────
const money = (n: number): string => `₱${Math.round(n).toLocaleString("en-US")}`;
const pct = (n: number, digits = 1): string => `${n.toFixed(digits)}%`;
const signedPct = (n: number): string => `${n >= 0 ? "+" : ""}${n.toFixed(1)}%`;

function asLocal(iso: string): Date {
  const [y, m, d] = iso.split("-").map(Number);
  return new Date(y, m - 1, d);
}
/** "Jan 5, 2026" — used where the year must be explicit. */
function fullDate(iso: string): string {
  return asLocal(iso).toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
}
/** "Jan 5", plus the year when the analyzed range spans several. */
function dayLabel(iso: string): string {
  return asLocal(iso).toLocaleDateString(undefined, {
    month: "short",
    day: "numeric",
    ...(spansYears.value ? { year: "numeric" } : {}),
  });
}
/** "Mon, Jan 5, 2026" — for the gap detail dialog. */
function longDate(iso: string): string {
  return asLocal(iso).toLocaleDateString(undefined, {
    weekday: "short",
    month: "short",
    day: "numeric",
    year: "numeric",
  });
}
function monthLabel(key: string): string {
  const [y, m] = key.split("-").map(Number);
  const short = new Date(y, m - 1, 1).toLocaleDateString(undefined, { month: "short" });
  return m === 1 ? `${short} '${String(y).slice(2)}` : short;
}

// ── Tier 1 tiles ───────────────────────────────────────────────────────────
const tiles = computed(() => {
  const b = report.value.baseline;
  return [
    { label: "Total Outflows", value: money(b.total_outflows) },
    { label: "True Spending", value: money(b.true_spending), sub: `${pct(b.true_spending_pct, 0)} of outflows` },
    { label: "Transactions", value: String(b.num_transactions) },
    { label: "Active Days", value: String(b.active_spending_days), sub: `of ${b.date_range_days} days` },
    { label: "Spend Frequency", value: pct(b.spending_frequency_pct, 0) },
    { label: "Avg / Txn", value: money(b.avg_per_transaction) },
    { label: "Avg / Active Day", value: money(b.avg_per_active_day) },
    { label: "Median Txn", value: money(b.median) },
  ];
});

// ── Charts ─────────────────────────────────────────────────────────────────
const LAST_MONTHS = 12;
const groupNoun = computed(() => (groupBy.value === "category" ? "category" : "tag"));

const stackedSource = computed(() =>
  groupBy.value === "category" ? report.value.stacked : report.value.stackedTags
);
const stackedData = computed<ChartData<"bar">>(() => {
  const s = stackedSource.value;
  const months = s.months.slice(-LAST_MONTHS);
  return {
    labels: months.map(monthLabel),
    datasets: s.series.map((name) => ({
      label: name,
      data: months.map((m) => s.matrix[m]?.[name] ?? 0),
      backgroundColor: s.colorOf[name],
      // hairline surface gap between stacked segments
      borderColor: "#ffffff",
      borderWidth: 1,
      borderRadius: 2,
    })),
  };
});
const stackedOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { stacked: true, grid: { display: false } }, y: { stacked: true } },
  plugins: { legend: { position: "bottom", labels: { boxWidth: 12, font: { size: 10 } } } },
  // Tap a segment → that category/tag's breakdown, scoped to the month tapped.
  onClick(event, _elements, chart) {
    if (!event.native) return;
    const hit = chart.getElementsAtEventForMode(event.native, "nearest", { intersect: true }, false);
    if (hit.length === 0) return;
    openSegment(hit[0].datasetIndex, hit[0].index);
  },
  onHover(event, _elements, chart) {
    const native = event.native;
    if (!(native?.target instanceof HTMLElement)) return;
    const hit = chart.getElementsAtEventForMode(native, "nearest", { intersect: true }, false);
    const overClickable = hit.length > 0 && stackedSource.value.series[hit[0].datasetIndex] !== OTHER_SERIES;
    native.target.style.cursor = overClickable ? "pointer" : "default";
  },
};

// vue-chartjs exposes the Chart.js instance on `.chart`; typed loosely because
// resetZoom comes from the zoom plugin's augmentation.
const rollingRef = ref<{ chart?: { resetZoom?: () => void } } | null>(null);
const rollingData = computed<ChartData<"line">>(() => {
  const pts = report.value.dailyPoints;
  return {
    labels: pts.map((p) => (spansYears.value ? p.date : p.date.slice(5))),
    datasets: [
      { label: "Daily", data: pts.map((p) => p.total), borderColor: "#D1D1D6", backgroundColor: "transparent", pointRadius: 0, borderWidth: 1 },
      { label: "7-day avg", data: pts.map((p) => p.avg7), borderColor: "#2B6FF0", backgroundColor: "transparent", pointRadius: 0, borderWidth: 2, tension: 0.3 },
      { label: "30-day avg", data: pts.map((p) => p.avg30), borderColor: "#FF9500", backgroundColor: "transparent", pointRadius: 0, borderWidth: 2, tension: 0.3 },
    ],
  };
});
const rollingOptions: ChartOptions<"line"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { ticks: { maxTicksLimit: 6 }, grid: { display: false } } },
  plugins: {
    legend: { position: "bottom", labels: { boxWidth: 12, font: { size: 10 } } },
    // Pinch (touch) or wheel to zoom the time axis, drag to pan when zoomed in
    // — dense histories (years of dailies) stay explorable on a phone.
    zoom: {
      zoom: { wheel: { enabled: true }, pinch: { enabled: true }, mode: "x" },
      pan: { enabled: true, mode: "x", threshold: 10 },
      limits: { x: { min: "original", max: "original" } },
    },
  },
};
function resetZoom(): void {
  rollingRef.value?.chart?.resetZoom?.();
}

// Donut + its value legend. Chart.js only reveals numbers in the tooltip, so we
// render our own legend rows with amount + share (top slices, tail in "Other").
const DONUT_SLICES = 8;
interface DonutRow {
  name: string;
  total: number;
  pct: number;
  color: string;
}
const donutRows = computed<DonutRow[]>(() => {
  const src = groupBy.value === "category" ? report.value.superCategories : report.value.categories;
  const grand = src.reduce((a, c) => a + c.total, 0);
  if (grand === 0) return [];
  const head = src.slice(0, DONUT_SLICES - 1);
  const tail = src.slice(DONUT_SLICES - 1);
  const rows = head.map((c) => ({ name: c.name, total: c.total, pct: (c.total / grand) * 100, color: c.color }));
  if (tail.length > 0) {
    const rest = tail.reduce((a, c) => a + c.total, 0);
    rows.push({ name: "Other", total: rest, pct: (rest / grand) * 100, color: "#8E8E93" });
  }
  return rows;
});
const donutData = computed<ChartData<"doughnut">>(() => ({
  labels: donutRows.value.map((r) => r.name),
  datasets: [
    {
      data: donutRows.value.map((r) => r.total),
      backgroundColor: donutRows.value.map((r) => r.color),
      borderColor: "#ffffff",
      borderWidth: 2,
    },
  ],
}));
const donutOptions: ChartOptions<"doughnut"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  plugins: { legend: { display: false } },
};

const dowData = computed<ChartData<"bar">>(() => {
  const d = report.value.dayOfWeek;
  return {
    labels: d.map((b) => b.key.slice(0, 3)),
    datasets: [{ label: "Spend", data: d.map((b) => b.total), backgroundColor: "#2B6FF0", borderRadius: 4 }],
  };
});
const dowOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { grid: { display: false } } },
  plugins: { legend: { display: false } },
};

// ── Tier 4 tiers (with a proportional bar) ─────────────────────────────────
const TIER_COLORS = ["#34C759", "#30B0C7", "#2B6FF0", "#FF9500", "#FF3B30", "#AF52DE"];
const tierRows = computed(() =>
  report.value.tiers.map((t, i) => ({ ...t, color: TIER_COLORS[i % TIER_COLORS.length] }))
);
const maxTierPct = computed(() => Math.max(1, ...report.value.tiers.map((t) => t.pct_of_total)));

// ── Tier 9 rankings & Tier 5 streaks/gaps ──────────────────────────────────
const topDays = computed(() => report.value.topDays);
const topTxns = computed(() => report.value.topTransactions);
const longestStreak = computed(() => report.value.streaks[0] ?? null);
const biggestGaps = computed(() => report.value.gaps.slice(0, 3));
const gapDetail = ref<Gap | null>(null);

// ── Tier 6 consistency & Tier 7 growth ─────────────────────────────────────
const mostConsistent = computed(() => report.value.consistency.slice(0, 5));
const fastestGrowing = computed(() => report.value.growth.slice(0, 5));
const coolingDown = computed(() =>
  report.value.growth
    .filter((g) => g.growth_pct !== null && g.growth_pct < 0)
    .slice(-5)
    .reverse()
);

// ── Drill-down navigation (breakdown pages inherit the active range) ───────
function openInsight(kind: string, extra: Record<string, string> = {}): void {
  router.push({
    path: `/insight/${kind}`,
    query: { from: resolvedRange.value.from, to: resolvedRange.value.to, ...extra },
  });
}
function openMetric(kind: MetricLinkInsight["metric"]): void {
  router.push({
    path: `/metrics/${kind}`,
    query: { from: resolvedRange.value.from, to: resolvedRange.value.to },
  });
}
// Donut slice → super-category breakdown (Category mode) or the tag (Tags mode).
// The folded "Other" slice → a page listing every remaining category/tag.
function openShare(r: DonutRow): void {
  if (r.name === "Other") {
    openInsight("other", { dim: groupBy.value });
    return;
  }
  openInsight(groupBy.value === "category" ? "super" : "category", { name: r.name });
}
// Stacked-bar segment → the tapped month's full breakdown (all series in one
// bar, the tapped one highlighted), clipped to that month (overrides the
// inherited from/to). `dim` tells the page whether series are super-categories
// or tags. "Other" isn't drillable.
function openSegment(datasetIndex: number, monthIdx: number): void {
  const s = stackedSource.value;
  const name = s.series[datasetIndex];
  if (!name || name === OTHER_SERIES) return;
  const monthKey = s.months.slice(-LAST_MONTHS)[monthIdx];
  if (!monthKey) return;
  const [y, m] = monthKey.split("-").map(Number);
  const lastDay = new Date(y, m, 0).getDate();
  openInsight("month", {
    name,
    dim: groupBy.value,
    from: `${monthKey}-01`,
    to: `${monthKey}-${String(lastDay).padStart(2, "0")}`,
  });
}

// ── Tier 8 lifestyle inflation (user income input) ─────────────────────────
const INCOME_KEY = "akon-money:income:v1";
const incomeBefore = ref("");
const incomeNow = ref("");
try {
  const saved = JSON.parse(localStorage.getItem(INCOME_KEY) || "{}");
  incomeBefore.value = saved.before ?? "";
  incomeNow.value = saved.now ?? "";
} catch {
  /* ignore */
}
watch([incomeBefore, incomeNow], ([before, now]) => {
  localStorage.setItem(INCOME_KEY, JSON.stringify({ before, now }));
});
const incomeMultiplier = computed(() => {
  const before = parseFloat(incomeBefore.value);
  const now = parseFloat(incomeNow.value);
  return before > 0 && now > 0 ? now / before : 0;
});
const inflation = computed(() =>
  incomeMultiplier.value > 0 ? lifestyleInflation(clipped.value, incomeMultiplier.value) : null
);
const INFLATION_COLOR: Record<string, string> = {
  Excellent: "#34C759",
  Good: "#34C759",
  Moderate: "#FF9500",
  "High creep": "#FF9500",
  Overshoot: "#FF3B30",
};
</script>

<template>
  <q-page class="q-pa-md">
    <div class="text-h5 q-mb-xs">Dashboard</div>

    <!-- Filter row: everything below re-computes against this range/grouping -->
    <div class="card q-pa-sm q-mb-xs">
      <div class="row items-center q-col-gutter-sm">
        <div class="col">
          <q-select
            v-model="rangePreset"
            :options="rangeOptions"
            emit-value
            map-options
            dense
            outlined
            label="Date range"
            behavior="menu"
          />
        </div>
        <div class="col-auto">
          <q-btn-toggle
            v-model="groupBy"
            no-caps
            dense
            unelevated
            toggle-color="primary"
            color="grey-3"
            text-color="grey-8"
            :options="[
              { label: 'Category', value: 'category' },
              { label: 'Tags', value: 'tag' },
            ]"
          />
        </div>
      </div>
      <DateRangeField
        v-if="rangePreset === 'custom'"
        v-model:from="customFrom"
        v-model:to="customTo"
        label="Custom range"
        class="q-mt-xs"
      />
    </div>
    <div class="text-caption text-grey-6 q-mb-sm">
      {{ rangeLabel }}
      <template v-if="hasData"> · {{ report.baseline.num_transactions }} transaction(s)</template>
    </div>

    <div v-if="!hasData && !loading" class="card q-pa-lg text-center text-grey-6">
      No spending in this range. Add an expense or widen the date range.
    </div>

    <template v-else>
      <!-- Cross-metric punch lines: compact takeaways that open the deeper metric page. -->
      <div v-if="smartInsights.length" class="card q-pa-md q-mb-sm">
        <div class="metric-label q-mb-sm">Smart insights</div>
        <div
          v-for="i in smartInsights"
          :key="i.text"
          class="smart-row tappable"
          role="button"
          @click="openMetric(i.metric)"
        >
          <q-icon name="insights" size="18px" class="smart-icon" />
          <span>{{ i.text }}</span>
          <q-icon name="chevron_right" size="16px" class="row-chevron" />
        </div>
      </div>

      <!-- Tier 1: summary tiles -->
      <div class="row q-col-gutter-sm q-mb-sm">
        <div v-for="t in tiles" :key="t.label" class="col-6">
          <div class="card q-pa-md tile">
            <div class="metric-label">{{ t.label }}</div>
            <div class="metric-value">{{ t.value }}</div>
            <div v-if="t.sub" class="tile-sub">{{ t.sub }}</div>
          </div>
        </div>
      </div>

      <!-- Distribution spread -->
      <div class="card q-pa-md q-mb-sm dist-row">
        <div v-for="p in [['P25', report.baseline.p25], ['Median', report.baseline.median], ['P75', report.baseline.p75], ['P90', report.baseline.p90], ['P95', report.baseline.p95]]" :key="p[0] as string" class="dist-cell">
          <div class="metric-label">{{ p[0] }}</div>
          <div class="dist-value">{{ money(p[1] as number) }}</div>
        </div>
      </div>

      <!-- Tier 2/3: monthly stacked -->
      <div class="card q-pa-md q-mb-sm">
        <div class="section-head tappable" role="button" @click="openInsight('months')">
          <span class="metric-label">Monthly spending by {{ groupNoun }}<q-icon name="chevron_right" size="16px" class="row-chevron" /></span>
          <span
            v-if="report.monthChange.change_pct !== null"
            class="mom-chip"
            :class="report.monthChange.abs_change >= 0 ? 'mom-up' : 'mom-down'"
          >
            <q-icon :name="report.monthChange.abs_change >= 0 ? 'arrow_upward' : 'arrow_downward'" size="12px" />
            {{ signedPct(report.monthChange.change_pct) }} MoM
          </span>
        </div>
        <div class="chart-box"><Bar :data="stackedData" :options="stackedOptions" /></div>
        <div class="text-caption text-grey-6 q-mt-xs">Tap a segment for that {{ groupNoun }}'s breakdown that month</div>
      </div>

      <!-- Rolling averages -->
      <div class="card q-pa-md q-mb-sm">
        <div class="section-head">
          <span class="metric-label">Daily spend · 7 &amp; 30-day average</span>
          <q-btn flat dense round size="sm" icon="zoom_out_map" aria-label="Reset zoom" @click="resetZoom" />
        </div>
        <div class="chart-box"><Line ref="rollingRef" :data="rollingData" :options="rollingOptions" /></div>
        <div class="text-caption text-grey-6 q-mt-xs">Pinch or scroll to zoom · drag to pan</div>
      </div>

      <!-- Share donut with a value legend -->
      <div class="card q-pa-md q-mb-sm">
        <div class="metric-label q-mb-sm">Share by {{ groupNoun }}</div>
        <div class="chart-box chart-sm"><Doughnut :data="donutData" :options="donutOptions" /></div>
        <div class="donut-legend q-mt-sm">
          <div
            v-for="r in donutRows"
            :key="r.name"
            class="rank-row tappable"
            role="button"
            @click="openShare(r)"
          >
            <span class="rank-name"><span class="dot" :style="{ background: r.color }"></span>{{ r.name }}</span>
            <span class="rank-mid">{{ money(r.total) }}</span>
            <span class="rank-val">{{ pct(r.pct) }}</span>
            <q-icon name="chevron_right" size="16px" class="row-chevron" />
          </div>
        </div>
      </div>

      <!-- Day of week -->
      <div class="card q-pa-md q-mb-sm">
        <div class="section-head tappable" role="button" @click="openInsight('dow')">
          <span class="metric-label">Spending by day of week<q-icon name="chevron_right" size="16px" class="row-chevron" /></span>
        </div>
        <div class="text-caption text-grey-6 q-mb-sm">Totals over {{ rangeLabel }}</div>
        <div class="chart-box chart-sm"><Bar :data="dowData" :options="dowOptions" /></div>
      </div>

      <!-- Tier 4: spending tiers (tap a tier for its transactions) -->
      <div class="card q-pa-md q-mb-sm">
        <div class="metric-label q-mb-sm">Spending tiers</div>
        <div
          v-for="t in tierRows"
          :key="t.label"
          class="tier-row tappable"
          role="button"
          @click="openInsight('tier', { label: t.label })"
        >
          <div class="tier-label">{{ t.label }}</div>
          <div class="tier-bar-track">
            <div class="tier-bar" :style="{ width: (t.pct_of_total / maxTierPct) * 100 + '%', background: t.color }"></div>
          </div>
          <div class="tier-meta">{{ t.count }} · {{ pct(t.pct_of_total, 0) }}</div>
          <q-icon name="chevron_right" size="16px" class="row-chevron" />
        </div>
      </div>

      <!-- Tier 9: top days & transactions -->
      <div class="row q-col-gutter-sm q-mb-sm">
        <div class="col-12 col-sm-6">
          <div class="card q-pa-md full-height">
            <div class="section-head tappable" role="button" @click="openInsight('days')">
              <span class="metric-label">Top spending days</span>
              <q-icon name="chevron_right" size="16px" class="row-chevron" />
            </div>
            <div v-for="d in topDays" :key="d.date" class="rank-row">
              <span class="rank-name">{{ dayLabel(d.date) }}</span>
              <span class="rank-val">{{ money(d.total) }}</span>
            </div>
          </div>
        </div>
        <div class="col-12 col-sm-6">
          <div class="card q-pa-md full-height">
            <div class="section-head tappable" role="button" @click="openInsight('transactions')">
              <span class="metric-label">Biggest transactions</span>
              <q-icon name="chevron_right" size="16px" class="row-chevron" />
            </div>
            <div v-for="t in topTxns" :key="t.id" class="rank-row">
              <span class="rank-name">
                <span class="dot" :style="{ background: t.color }"></span>{{ t.category }}
              </span>
              <span class="rank-val">{{ money(t.amount) }}</span>
            </div>
          </div>
        </div>
      </div>

      <!-- Tier 5: streaks & gaps -->
      <div class="row q-col-gutter-sm q-mb-sm">
        <div class="col-6">
          <div class="card q-pa-md full-height">
            <div class="metric-label">Longest streak</div>
            <div class="metric-value">{{ longestStreak ? longestStreak.length : 0 }}<span class="unit"> days</span></div>
            <div v-if="longestStreak" class="tile-sub">
              {{ dayLabel(longestStreak.start) }} – {{ dayLabel(longestStreak.end) }}
            </div>
          </div>
        </div>
        <div class="col-6">
          <div class="card q-pa-md full-height">
            <div class="metric-label q-mb-xs">Biggest gaps</div>
            <div v-if="biggestGaps.length === 0" class="tile-sub">No gaps — spent every day.</div>
            <div
              v-for="g in biggestGaps"
              :key="g.from"
              class="rank-row tappable"
              role="button"
              @click="gapDetail = g"
            >
              <span class="rank-name">{{ dayLabel(g.from) }} → {{ dayLabel(g.to) }}</span>
              <span class="rank-val">{{ g.days }}d</span>
            </div>
          </div>
        </div>
      </div>

      <!-- Multi-month analytics (need ≥4 months of history) -->
      <template v-if="report.hasEnoughHistory">
        <!-- Tier 6: consistency -->
        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Most consistent tags</div>
          <div class="rank-head">
            <span>Tag</span><span>Presence</span><span>Volatility</span>
          </div>
          <div
            v-for="c in mostConsistent"
            :key="c.name"
            class="rank-row tappable"
            role="button"
            @click="openInsight('category', { name: c.name })"
          >
            <span class="rank-name"><span class="dot" :style="{ background: c.color }"></span>{{ c.name }}</span>
            <span class="rank-mid">{{ pct(c.presence_pct, 0) }}</span>
            <span class="rank-val">CV {{ c.cv_all_months.toFixed(2) }}</span>
            <q-icon name="chevron_right" size="16px" class="row-chevron" />
          </div>
        </div>

        <!-- Tier 7: growth -->
        <div class="row q-col-gutter-sm q-mb-sm">
          <div class="col-12 col-sm-6">
            <div class="card q-pa-md full-height">
              <div class="metric-label q-mb-sm">Fastest growing</div>
              <div
                v-for="g in fastestGrowing"
                :key="g.name"
                class="rank-row tappable"
                role="button"
                @click="openInsight('category', { name: g.name })"
              >
                <span class="rank-name"><span class="dot" :style="{ background: g.color }"></span>{{ g.name }}</span>
                <span class="rank-val grow-up">{{ g.growth_pct === null ? "New" : signedPct(g.growth_pct) }}</span>
              </div>
            </div>
          </div>
          <div class="col-12 col-sm-6">
            <div class="card q-pa-md full-height">
              <div class="metric-label q-mb-sm">Cooling down</div>
              <div v-if="coolingDown.length === 0" class="tile-sub">Nothing trending down.</div>
              <div
                v-for="g in coolingDown"
                :key="g.name"
                class="rank-row tappable"
                role="button"
                @click="openInsight('category', { name: g.name })"
              >
                <span class="rank-name"><span class="dot" :style="{ background: g.color }"></span>{{ g.name }}</span>
                <span class="rank-val grow-down">{{ signedPct(g.growth_pct as number) }}</span>
              </div>
            </div>
          </div>
        </div>

        <!-- Tier 8: lifestyle inflation -->
        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Lifestyle inflation</div>
          <div class="text-caption text-grey-7 q-mb-sm">
            Compare your spending growth to your income growth. Enter monthly income then vs. now.
          </div>
          <div class="row q-col-gutter-sm">
            <q-input v-model="incomeBefore" class="col" type="number" inputmode="decimal" dense outlined label="Income before" prefix="₱" />
            <q-input v-model="incomeNow" class="col" type="number" inputmode="decimal" dense outlined label="Income now" prefix="₱" />
          </div>
          <div v-if="inflation" class="inflation-result q-mt-md">
            <div class="inflation-badge" :style="{ background: INFLATION_COLOR[inflation.tier] }">
              {{ inflation.tier }}
            </div>
            <div class="inflation-stats">
              <div>Spending ×{{ inflation.spending_multiplier.toFixed(2) }}</div>
              <div>Income ×{{ inflation.income_multiplier.toFixed(2) }}</div>
              <div>Ratio {{ inflation.inflation_ratio.toFixed(2) }}</div>
            </div>
          </div>
          <div v-else-if="incomeMultiplier > 0" class="tile-sub q-mt-sm">
            Not enough spending history in the first half to compare.
          </div>
        </div>
      </template>

      <div v-else class="card q-pa-md q-mb-sm text-grey-6 text-caption">
        <q-icon name="hourglass_empty" size="16px" class="q-mr-xs" />
        Consistency, growth and lifestyle-inflation analysis unlock after
        {{ 4 - report.monthCount }} more month(s) of history in this range.
      </div>
    </template>

    <!-- Gap detail -->
    <q-dialog :model-value="gapDetail !== null" @update:model-value="gapDetail = null">
      <q-card v-if="gapDetail" class="gap-card">
        <q-card-section class="q-pb-none">
          <div class="text-h6">{{ gapDetail.days }}-day gap</div>
          <div class="text-caption text-grey-7">No spending was recorded between these days.</div>
        </q-card-section>
        <q-card-section>
          <div class="rank-row">
            <span class="rank-name">Last spend before</span>
            <span class="rank-val">{{ longDate(gapDetail.from) }}</span>
          </div>
          <div class="rank-row">
            <span class="rank-name">Next spend after</span>
            <span class="rank-val">{{ longDate(gapDetail.to) }}</span>
          </div>
          <div class="rank-row">
            <span class="rank-name">Quiet days in between</span>
            <span class="rank-val">{{ gapDetail.days - 1 }}</span>
          </div>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="Close" />
        </q-card-actions>
      </q-card>
    </q-dialog>
  </q-page>
</template>

<style scoped>
.tile {
  height: 100%;
}
.tile-sub {
  color: var(--ios-muted);
  font-size: 0.72rem;
  margin-top: 2px;
}
.unit {
  font-size: 0.9rem;
  font-weight: 600;
  color: var(--ios-muted);
}
.full-height {
  height: 100%;
}
.chart-box {
  position: relative;
  height: 240px;
}
.chart-sm {
  height: 180px;
}
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}
.tappable {
  cursor: pointer;
}
.row-chevron {
  color: var(--ios-muted);
  flex: none;
}
.smart-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 8px 0;
  border-top: 1px solid rgba(0, 0, 0, 0.05);
  font-size: 13px;
  line-height: 1.35;
}
.smart-row:first-of-type {
  border-top: none;
}
.smart-row span {
  flex: 1;
}
.smart-icon {
  color: #2b6ff0;
  flex: none;
  margin-top: 1px;
}
.mom-chip {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  font-size: 11px;
  font-weight: 700;
  padding: 2px 8px;
  border-radius: 999px;
}
.mom-up {
  color: #b3261e;
  background: rgba(255, 59, 48, 0.12);
}
.mom-down {
  color: #1e8e3e;
  background: rgba(52, 199, 89, 0.14);
}
.dist-row {
  display: flex;
  justify-content: space-between;
  gap: 4px;
}
.dist-cell {
  text-align: center;
  flex: 1;
}
.dist-value {
  font-size: 0.82rem;
  font-weight: 700;
}
.tier-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 6px 0;
}
.tier-label {
  width: 62px;
  font-size: 12px;
  font-weight: 600;
}
.tier-bar-track {
  flex: 1;
  height: 8px;
  background: #f0f0f3;
  border-radius: 999px;
  overflow: hidden;
}
.tier-bar {
  height: 100%;
  border-radius: 999px;
  transition: width 0.3s ease;
}
.tier-meta {
  width: 74px;
  text-align: right;
  font-size: 11px;
  color: var(--ios-muted);
}
.rank-head {
  display: flex;
  justify-content: space-between;
  font-size: 10px;
  text-transform: uppercase;
  letter-spacing: 0.4px;
  color: var(--ios-muted);
  margin-bottom: 4px;
}
.rank-head span:nth-child(2) {
  margin-left: auto;
  margin-right: 16px;
}
.rank-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 5px 0;
  border-top: 1px solid rgba(0, 0, 0, 0.05);
  font-size: 13px;
}
.rank-row:first-of-type {
  border-top: none;
}
.rank-name {
  display: flex;
  align-items: center;
  gap: 6px;
  color: #1c1c1e;
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rank-mid {
  color: var(--ios-muted);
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
.grow-up {
  color: #1e8e3e;
}
.grow-down {
  color: #b3261e;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
}
.donut-legend {
  border-top: 1px solid rgba(0, 0, 0, 0.05);
  padding-top: 4px;
}
.gap-card {
  width: 100%;
  max-width: 380px;
}
.inflation-result {
  display: flex;
  align-items: center;
  gap: 12px;
}
.inflation-badge {
  color: #fff;
  font-weight: 700;
  font-size: 13px;
  padding: 6px 14px;
  border-radius: 10px;
}
.inflation-stats {
  display: flex;
  gap: 14px;
  font-size: 12px;
  color: #1c1c1e;
  font-variant-numeric: tabular-nums;
}
</style>
