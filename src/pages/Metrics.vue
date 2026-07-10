<script setup lang="ts">
import { computed, onMounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { Bar, Line } from "vue-chartjs";
import type { ChartData, ChartOptions } from "chart.js";
import { useQuasar } from "quasar";
import { records, ensureLoaded } from "../lib/expenses-store";
import { notify } from "../lib/notify";
import { errorMessage } from "../lib/errors";
import CategoryChipPicker from "../components/CategoryChipPicker.vue";
import {
  applyScenario,
  extendedMetrics,
  type MetricLinkInsight,
  type ProjectionMethod,
  type ScenarioRule,
  type ScenarioRuleType,
  type ZScoreAnomaly,
} from "../lib/extended-metrics";
import "../lib/charts";

type MetricKind = MetricLinkInsight["metric"];
type RuleInputType = "multiplier" | "cap-monthly" | "zero-months";

interface CategoryChipOption {
  label: string;
  value: string;
  color?: string;
  count?: number;
  meta?: string;
  hint?: string;
}

interface StoredProjection {
  targetMonth: string;
  method: ProjectionMethod;
  central: number;
  low: number;
  high: number;
  savedAt: string;
}

interface SavedScenario {
  name: string;
  rules: ScenarioRule[];
}

const route = useRoute();
const router = useRouter();
const $q = useQuasar();

const METRICS: { kind: MetricKind; label: string; icon: string }[] = [
  { kind: "anomalies", label: "Z-score", icon: "warning" },
  { kind: "rolling", label: "Recent", icon: "timeline" },
  { kind: "impulse", label: "Impulse", icon: "bolt" },
  { kind: "momentum", label: "Momentum", icon: "trending_up" },
  { kind: "projection", label: "Next month", icon: "query_stats" },
  { kind: "year-end", label: "Year end", icon: "flag" },
  { kind: "scenarios", label: "What-if", icon: "science" },
];

const metricTitle: Record<MetricKind, string> = {
  anomalies: "Z-score anomalies",
  rolling: "Rolling baseline anomalies",
  impulse: "Impulse score",
  momentum: "Spending momentum",
  projection: "Next-month projection",
  "year-end": "End-of-year projection",
  scenarios: "What-if scenarios",
};

onMounted(() => {
  void ensureLoaded().catch((e) => {
    if (records.value.length === 0) notify($q, { type: "negative", message: errorMessage(e) });
  });
});

function goBack(): void {
  if (window.history.length > 1) router.back();
  else router.push("/dashboard");
}

const kind = computed<MetricKind>(() => {
  const raw = String(route.params.kind ?? "anomalies") as MetricKind;
  return METRICS.some((m) => m.kind === raw) ? raw : "anomalies";
});
const from = computed(() => String(route.query.from ?? ""));
const to = computed(() => String(route.query.to ?? ""));

function navigateMetric(next: MetricKind): void {
  router.replace({ path: `/metrics/${next}`, query: { from: from.value, to: to.value } });
}

function isoToday(): string {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

function asLocal(iso: string): Date {
  const [y, m, d] = iso.split("-").map(Number);
  return new Date(y, m - 1, d);
}

function fullDate(iso: string): string {
  return asLocal(iso).toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
}

function monthShort(key: string): string {
  const [y, m] = key.split("-").map(Number);
  const label = new Date(y, m - 1, 1).toLocaleDateString(undefined, { month: "short" });
  return m === 1 ? `${label} '${String(y).slice(2)}` : label;
}

function addMonths(key: string, n: number): string {
  const [y, m] = key.split("-").map(Number);
  const idx = y * 12 + (m - 1) + n;
  return `${Math.floor(idx / 12)}-${String((idx % 12) + 1).padStart(2, "0")}`;
}

const money = (n: number): string => `₱${Math.round(n).toLocaleString("en-US")}`;
const pct = (n: number, digits = 0): string => `${n.toFixed(digits)}%`;
const signedPct = (n: number): string => `${n >= 0 ? "+" : ""}${n.toFixed(1)}%`;

const IMPULSE_THRESHOLD_KEY = "akon-money:metrics:impulse-threshold:v1";
const IMPULSE_CATS_KEY = "akon-money:metrics:impulse-cats:v1";
const PROJECTION_METHOD_KEY = "akon-money:metrics:projection-method:v1";
const PROJECTION_STORE_KEY = "akon-money:metrics:projection-store:v1";
const SAVED_SCENARIOS_KEY = "akon-money:metrics:saved-scenarios:v1";

const impulseThreshold = ref(100);
const impulseCategories = ref<string[]>([]);
const projectionMethod = ref<ProjectionMethod>("weighted");
const savedProjections = ref<StoredProjection[]>([]);
const savedScenarios = ref<SavedScenario[]>([]);
const anomalyFeedExpanded = ref(false);
const rollingFeedExpanded = ref(false);

try {
  const threshold = Number(localStorage.getItem(IMPULSE_THRESHOLD_KEY));
  if (threshold > 0) impulseThreshold.value = threshold;
  const cats = JSON.parse(localStorage.getItem(IMPULSE_CATS_KEY) || "null");
  if (Array.isArray(cats)) impulseCategories.value = cats.filter((x) => typeof x === "string");
  const method = localStorage.getItem(PROJECTION_METHOD_KEY);
  if (method === "trailing" || method === "linear" || method === "weighted") projectionMethod.value = method;
  const projections = JSON.parse(localStorage.getItem(PROJECTION_STORE_KEY) || "[]");
  if (Array.isArray(projections)) savedProjections.value = projections;
  const scenarios = JSON.parse(localStorage.getItem(SAVED_SCENARIOS_KEY) || "[]");
  if (Array.isArray(scenarios)) savedScenarios.value = scenarios;
} catch {
  /* corrupted local metric settings; fall back to defaults */
}

// One engine pass. The previous second "default" pass existed only to read
// `impulse.availableCategories`, which is independent of the active selection —
// so it was pure redundant work on every reactive tick.
const report = computed(() =>
  extendedMetrics(records.value, {
    from: from.value,
    to: to.value,
    impulseThreshold: impulseThreshold.value,
    impulseCategories: impulseCategories.value,
    projectionMethod: projectionMethod.value,
  })
);
const availableImpulseCategories = computed(() => report.value.impulse.availableCategories);
const hasData = computed(() => report.value.transactions.length > 0);
const yearEnd = computed(() => report.value.yearEnd);
const rangeSub = computed(() => {
  const txns = report.value.transactions;
  if (txns.length === 0) return "No true-spending transactions in this range";
  return `${fullDate(txns[0].date)} - ${fullDate(txns[txns.length - 1].date)} · transfer-only expenses excluded`;
});

watch(impulseThreshold, (v) => localStorage.setItem(IMPULSE_THRESHOLD_KEY, String(v)));
watch(impulseCategories, (v) => localStorage.setItem(IMPULSE_CATS_KEY, JSON.stringify(v)), { deep: true });
watch(projectionMethod, (v) => localStorage.setItem(PROJECTION_METHOD_KEY, v));
watch(savedProjections, (v) => localStorage.setItem(PROJECTION_STORE_KEY, JSON.stringify(v)), { deep: true });
watch(savedScenarios, (v) => localStorage.setItem(SAVED_SCENARIOS_KEY, JSON.stringify(v)), { deep: true });
watch(
  availableImpulseCategories,
  (cats) => {
    if (impulseCategories.value.length === 0) impulseCategories.value = cats.filter((c) => c.defaultIncluded).map((c) => c.category);
  },
  { immediate: true }
);

const impulseCategoryOptions = computed<CategoryChipOption[]>(() =>
  availableImpulseCategories.value.map((c) => ({
    label: c.category,
    value: c.category,
    color: c.color,
    count: c.count,
  }))
);
const defaultImpulseCategories = computed(() =>
  availableImpulseCategories.value.filter((c) => c.defaultIncluded).map((c) => c.category)
);
const impulseCategoryModel = computed<string | string[]>({
  get: () => impulseCategories.value,
  set: (v) => {
    impulseCategories.value = Array.isArray(v) ? v : v ? [v] : [];
  },
});

function anomalyCopy(a: ZScoreAnomaly): string {
  const ratio = a.multipleOfMedian ? `${a.multipleOfMedian.toFixed(1)}x larger than your typical ${a.category} transaction` : `larger than usual for ${a.category}`;
  return `${ratio} (median ${money(a.median)}).`;
}

const anomalyRateData = computed<ChartData<"line", number[], string>>(() => ({
  labels: report.value.zScore.monthlyRates.map((m) => monthShort(m.month)),
  datasets: [
    { label: "Anomaly rate", data: report.value.zScore.monthlyRates.map((m) => m.rate), borderColor: "#FF3B30", backgroundColor: "rgba(255,59,48,0.12)", tension: 0.25, fill: true, pointRadius: 2 },
    { label: "5% baseline", data: report.value.zScore.monthlyRates.map(() => report.value.zScore.baselinePct), borderColor: "#8E8E93", borderDash: [4, 4], pointRadius: 0 },
  ],
}));
const anomalyRateOptions: ChartOptions<"line"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { grid: { display: false } }, y: { ticks: { callback: (v) => `${v}%` } } },
  plugins: { legend: { position: "bottom", labels: { boxWidth: 12, font: { size: 10 } } } },
};

const selectedAnomalyId = ref<number | null>(null);
const selectedAnomaly = computed(() => report.value.zScore.anomalies.find((a) => a.id === selectedAnomalyId.value) ?? null);
const visibleAnomalies = computed(() => report.value.zScore.anomalies.slice(0, anomalyFeedExpanded.value ? 60 : 8));
const anomalyHistogram = computed<ChartData<"bar", number[], string>>(() => {
  const a = selectedAnomaly.value;
  if (!a) return { labels: [], datasets: [] };
  const amounts = report.value.transactions.filter((t) => t.category === a.category).map((t) => t.amount);
  const max = Math.max(a.amount, ...amounts);
  const bucketCount = 8;
  const step = max > 0 ? max / bucketCount : 1;
  const counts = new Array(bucketCount).fill(0);
  for (const amount of amounts) counts[Math.min(bucketCount - 1, Math.floor(amount / step))] += 1;
  const highlight = Math.min(bucketCount - 1, Math.floor(a.amount / step));
  return {
    labels: counts.map((_, i) => `${money(i * step)}-${money((i + 1) * step)}`),
    datasets: [{ label: a.category, data: counts, backgroundColor: counts.map((_, i) => (i === highlight ? "#FF3B30" : "#D1D1D6")), borderRadius: 4 }],
  };
});
const histogramOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { ticks: { maxRotation: 0, autoSkip: true, maxTicksLimit: 4 }, grid: { display: false } } },
  plugins: { legend: { display: false } },
};

function heatCount(category: string, month: string): number {
  return report.value.zScore.heatmap.find((c) => c.category === category && c.month === month)?.count ?? 0;
}

const maxAnomalyHeat = computed(() => Math.max(1, ...report.value.zScore.heatmap.map((c) => c.count)));

function heatStyle(count: number, max: number, color = "255,59,48"): Record<string, string> {
  const alpha = count === 0 ? 0.05 : 0.18 + (count / max) * 0.72;
  return { background: `rgba(${color}, ${alpha})` };
}

const rollingMode = ref<"rolling" | "historical" | "both">("rolling");
const selectedRollingCategory = ref("");
const rollingCategory = computed(() => selectedRollingCategory.value && report.value.rolling.seriesByCategory[selectedRollingCategory.value]
  ? selectedRollingCategory.value
  : report.value.rolling.categories[0] ?? "");
const rollingCategoryOptions = computed<CategoryChipOption[]>(() => {
  const colorOf = new Map(report.value.transactions.map((t) => [t.category, t.color]));
  return report.value.rolling.categories.map((category) => ({
    label: category,
    value: category,
    color: colorOf.get(category) ?? "#2B6FF0",
    count: report.value.rolling.seriesByCategory[category]?.length ?? 0,
  }));
});
const rollingCategoryModel = computed<string | string[]>({
  get: () => selectedRollingCategory.value,
  set: (v) => {
    selectedRollingCategory.value = Array.isArray(v) ? v[0] ?? "" : v;
  },
});
watch(
  () => report.value.rolling.categories,
  (cats) => {
    if (!selectedRollingCategory.value && cats[0]) selectedRollingCategory.value = cats[0];
  },
  { immediate: true }
);

const comparisonAnomalies = computed(() => {
  const rollingIds = new Set(report.value.rolling.anomalies.map((a) => a.id));
  const zIds = new Set(report.value.zScore.anomalies.map((a) => a.id));
  const rows = report.value.transactions
    .filter((t) => {
      const rolling = rollingIds.has(t.id);
      const historical = zIds.has(t.id);
      if (rollingMode.value === "rolling") return rolling;
      if (rollingMode.value === "historical") return historical;
      return rolling && historical;
    })
    .sort((a, b) => b.dayIndex - a.dayIndex || b.id - a.id)
    .slice(0, 60);
  return rows.map((t) => ({ txn: t, rolling: rollingIds.has(t.id), historical: zIds.has(t.id) }));
});
const visibleComparisonAnomalies = computed(() => comparisonAnomalies.value.slice(0, rollingFeedExpanded.value ? 60 : 8));

const impulseTrendIcon = computed(() => {
  if (report.value.impulse.trend === "up") return "trending_up";
  if (report.value.impulse.trend === "down") return "trending_down";
  return "trending_flat";
});

const rollingData = computed<ChartData<"line", (number | null)[], string>>(() => {
  const pts = report.value.rolling.seriesByCategory[rollingCategory.value] ?? [];
  return {
    labels: pts.map((p) => p.date.slice(5)),
    datasets: [
      { label: "30-day rolling median", data: pts.map((p) => p.rollingMedian), borderColor: "#2B6FF0", backgroundColor: "transparent", pointRadius: 0, borderWidth: 2, tension: 0.25 },
      { label: "Transactions", data: pts.map((p) => p.amount), borderColor: "#8E8E93", backgroundColor: "#8E8E93", pointRadius: 3, showLine: false },
      { label: "Flagged", data: pts.map((p) => (p.isFlagged ? p.amount : null)), borderColor: "#FF3B30", backgroundColor: "#FF3B30", pointRadius: 5, showLine: false },
    ],
  };
});
const rollingOptions: ChartOptions<"line"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { ticks: { maxTicksLimit: 6 }, grid: { display: false } }, y: { beginAtZero: true } },
  plugins: { legend: { position: "bottom", labels: { boxWidth: 12, font: { size: 10 } } } },
};

function laneLeft(day: number): string {
  const range = Math.max(1, report.value.rolling.maxDay - report.value.rolling.minDay);
  return `${((day - report.value.rolling.minDay) / range) * 100}%`;
}

function laneWidth(start: number, end: number): string {
  const range = Math.max(1, report.value.rolling.maxDay - report.value.rolling.minDay);
  return `${Math.max(1, ((end - start + 1) / range) * 100)}%`;
}

const impulseMonthlyData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: report.value.impulse.monthly.map((m) => monthShort(m.month)),
  datasets: [
    { label: "Impulse total", data: report.value.impulse.monthly.map((m) => m.impulseTotal), backgroundColor: "rgba(43,111,240,0.35)", borderColor: "#2B6FF0", borderRadius: 4, yAxisID: "y" },
    { type: "line", label: "Impulse rate", data: report.value.impulse.monthly.map((m) => m.rate), borderColor: "#FF9500", backgroundColor: "#FF9500", pointRadius: 3, tension: 0.25, yAxisID: "y1" },
  ],
} as ChartData<"bar", number[], string>));
const impulseMonthlyOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: {
    x: { grid: { display: false } },
    y: { beginAtZero: true, position: "left" },
    y1: { beginAtZero: true, position: "right", grid: { drawOnChartArea: false }, ticks: { callback: (v) => `${v}%` } },
  },
  plugins: { legend: { position: "bottom", labels: { boxWidth: 12, font: { size: 10 } } } },
};
const impulseCategoryData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: report.value.impulse.topCategories.slice(0, 8).map((c) => c.category),
  datasets: [
    { label: "Count", data: report.value.impulse.topCategories.slice(0, 8).map((c) => c.count), backgroundColor: "#2B6FF0", borderRadius: 4 },
  ],
}));
const horizontalBarOptions: ChartOptions<"bar"> = {
  indexAxis: "y",
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { beginAtZero: true }, y: { grid: { display: false } } },
  plugins: { legend: { display: false } },
};
const maxImpulseHeat = computed(() => Math.max(1, ...report.value.impulse.dayTime.map((c) => c.count)));

const momentumBinData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: report.value.momentum.ratioBins.map((b) => b.label),
  datasets: [{ label: "Events", data: report.value.momentum.ratioBins.map((b) => b.count), backgroundColor: "#5856D6", borderRadius: 4 }],
}));
const momentumCategoryData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: report.value.momentum.byCategory.slice(0, 8).map((c) => c.category),
  datasets: [{ label: "Momentum ratio", data: report.value.momentum.byCategory.slice(0, 8).map((c) => c.averageRatio), backgroundColor: "#FF9500", borderRadius: 4 }],
}));
const barOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { grid: { display: false } }, y: { beginAtZero: true } },
  plugins: { legend: { display: false } },
};
const selectedMomentumId = ref<number | null>(null);
const selectedMomentumEvent = computed(() => report.value.momentum.events.find((e) => e.id === selectedMomentumId.value) ?? report.value.momentum.events[0] ?? null);

const projectionMethodOptions: { label: string; value: ProjectionMethod }[] = [
  { label: "Weighted", value: "weighted" },
  { label: "Trailing avg", value: "trailing" },
  { label: "Linear", value: "linear" },
];
const projectionFanData = computed<ChartData<"line", (number | null)[], string>>(() => {
  const actual = report.value.projection.actual.slice(-12);
  const forecast = report.value.projection.forecast;
  const labels = [...actual.map((m) => monthShort(m.month)), ...forecast.map((m) => monthShort(m.month))];
  const actualValues: (number | null)[] = [...actual.map((m) => m.total), ...forecast.map(() => null)];
  const lastActual = actual[actual.length - 1]?.total ?? null;
  const prefix = new Array(Math.max(0, actual.length - 1)).fill(null) as (number | null)[];
  return {
    labels,
    datasets: [
      { label: "Actual", data: actualValues, borderColor: "#2B6FF0", backgroundColor: "transparent", pointRadius: 2, borderWidth: 2 },
      { label: "Lower band", data: [...prefix, lastActual, ...forecast.map((p) => p.low)], borderColor: "rgba(43,111,240,0)", backgroundColor: "rgba(43,111,240,0)", pointRadius: 0 },
      { label: "Confidence band", data: [...prefix, lastActual, ...forecast.map((p) => p.high)], borderColor: "rgba(43,111,240,0)", backgroundColor: "rgba(43,111,240,0.16)", pointRadius: 0, fill: "-1" },
      { label: "Projection", data: [...prefix, lastActual, ...forecast.map((p) => p.central)], borderColor: "#FF9500", borderDash: [5, 5], backgroundColor: "transparent", pointRadius: 3, borderWidth: 2 },
    ],
  };
});
const projectionOptions: ChartOptions<"line"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { ticks: { maxTicksLimit: 8 }, grid: { display: false } }, y: { beginAtZero: true } },
  plugins: { legend: { position: "bottom", labels: { boxWidth: 12, font: { size: 10 } } } },
};
const actualByMonth = computed(() => new Map(report.value.projection.actual.map((m) => [m.month, m.total])));
const projectionAccuracyRows = computed(() =>
  savedProjections.value
    .filter((p) => actualByMonth.value.has(p.targetMonth))
    .map((p) => ({ ...p, actual: actualByMonth.value.get(p.targetMonth) ?? 0, errorPct: p.central ? (((actualByMonth.value.get(p.targetMonth) ?? 0) - p.central) / p.central) * 100 : 0 }))
    .slice(-12)
);
const accuracyData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: projectionAccuracyRows.value.map((r) => monthShort(r.targetMonth)),
  datasets: [
    { label: "Projected", data: projectionAccuracyRows.value.map((r) => r.central), backgroundColor: "rgba(43,111,240,0.45)", borderRadius: 4 },
    { label: "Actual", data: projectionAccuracyRows.value.map((r) => r.actual), backgroundColor: "rgba(255,149,0,0.55)", borderRadius: 4 },
  ],
}));

function recordProjection(): void {
  const next = report.value.projection.nextMonth;
  if (!next) return;
  const rest = savedProjections.value.filter((p) => !(p.targetMonth === next.month && p.method === projectionMethod.value));
  savedProjections.value = [...rest, { targetMonth: next.month, method: projectionMethod.value, central: next.central, low: next.low, high: next.high, savedAt: isoToday() }];
}

const paceData = computed<ChartData<"line", (number | null)[], string>>(() => ({
  labels: yearEnd.value?.pace.map((p) => p.label) ?? [],
  datasets: [
    { label: "Current year", data: yearEnd.value?.pace.map((p) => p.current) ?? [], borderColor: "#2B6FF0", backgroundColor: "transparent", pointRadius: 0, borderWidth: 2 },
    { label: "Prior year", data: yearEnd.value?.pace.map((p) => p.prior) ?? [], borderColor: "#8E8E93", borderDash: [4, 4], backgroundColor: "transparent", pointRadius: 0 },
    { label: "Projection", data: yearEnd.value?.pace.map((p) => p.projection) ?? [], borderColor: "#FF9500", backgroundColor: "transparent", pointRadius: 0, borderWidth: 2 },
  ],
}));
const yearCategoryData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: yearEnd.value?.categories.slice(0, 8).map((c) => c.category) ?? [],
  datasets: [
    { label: "Projected", data: yearEnd.value?.categories.slice(0, 8).map((c) => c.projectedAnnual) ?? [], backgroundColor: "#2B6FF0", borderRadius: 4 },
    { label: "Prior year", data: yearEnd.value?.categories.slice(0, 8).map((c) => c.priorAnnual) ?? [], backgroundColor: "#D1D1D6", borderRadius: 4 },
  ],
}));
const remainingData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: yearEnd.value?.remainingMonths.map((m) => monthShort(m.month)) ?? [],
  datasets: [
    { label: "Spent", data: yearEnd.value?.remainingMonths.map((m) => m.actual ?? 0) ?? [], backgroundColor: "#2B6FF0", borderRadius: 4 },
    { label: "Projected", data: yearEnd.value?.remainingMonths.map((m) => m.projected ?? 0) ?? [], backgroundColor: "rgba(43,111,240,0.25)", borderRadius: 4 },
  ],
}));
const budgetTarget = ref("");
const budgetPlan = computed(() => {
  const y = yearEnd.value;
  const budget = Number(budgetTarget.value);
  if (!y || budget <= 0) return null;
  const monthsLeft = Math.max(1, y.remainingMonths.filter((m) => m.projected !== null).length);
  const remaining = budget - y.ytd;
  const monthlyCap = remaining / monthsLeft;
  const reductionPct = y.monthlyRunRate > 0 ? Math.max(0, (1 - monthlyCap / y.monthlyRunRate) * 100) : 0;
  return { monthlyCap, reductionPct, over: monthlyCap < y.monthlyRunRate };
});

const scenarioRules = ref<ScenarioRule[]>([]);
const scenarioName = ref("");
const ruleCategory = ref("");
const ruleType = ref<RuleInputType>("multiplier");
const ruleValue = ref<number>(50);
const targetSavings = ref("");
const goalAmount = ref("");
const currentMonthlySavings = ref("");
const ruleTypeOptions: { label: string; value: RuleInputType }[] = [
  { label: "Multiply by %", value: "multiplier" },
  { label: "Monthly cap", value: "cap-monthly" },
  { label: "Zero months", value: "zero-months" },
];
const scenarioCategoryOptions = computed<CategoryChipOption[]>(() => report.value.scenarios.categories.map((c) => ({
  label: c.category,
  value: c.category,
  color: c.color,
  meta: `${money(c.baselineMonthly)}/mo`,
  hint: `${Math.round(c.baselineMonthly)} projected monthly`,
})));
const ruleCategoryModel = computed<string | string[]>({
  get: () => ruleCategory.value,
  set: (v) => {
    ruleCategory.value = Array.isArray(v) ? v[0] ?? "" : v;
  },
});
watch(scenarioCategoryOptions, (opts) => {
  if (!ruleCategory.value && opts[0]) ruleCategory.value = opts[0].value;
}, { immediate: true });
const scenarioImpact = computed(() => applyScenario(report.value.scenarios.categories, scenarioRules.value));
const scenarioComparisonData = computed<ChartData<"bar", number[], string>>(() => {
  const rows = scenarioImpact.value.categories.filter((c) => c.savings > 0).slice(0, 8);
  return {
    labels: rows.map((r) => r.category),
    datasets: [
      { label: "Baseline", data: rows.map((r) => r.baselineAnnual), backgroundColor: "#D1D1D6", borderRadius: 4 },
      { label: "Scenario", data: rows.map((r) => r.scenarioAnnual), backgroundColor: "#34C759", borderRadius: 4 },
    ],
  };
});
const scenarioCumulativeData = computed<ChartData<"line", number[], string>>(() => {
  const actual = report.value.projection.actual;
  const start = report.value.projection.nextMonth?.month ?? actual[actual.length - 1]?.month ?? "2026-01";
  const labels = Array.from({ length: 12 }, (_, i) => monthShort(addMonths(start, i)));
  const baselineMonthly = scenarioImpact.value.baselineAnnual / 12;
  const scenarioMonthly = scenarioImpact.value.scenarioAnnual / 12;
  return {
    labels,
    datasets: [
      { label: "Baseline cumulative", data: labels.map((_, i) => baselineMonthly * (i + 1)), borderColor: "#8E8E93", borderDash: [4, 4], backgroundColor: "transparent", pointRadius: 0 },
      { label: "Scenario cumulative", data: labels.map((_, i) => scenarioMonthly * (i + 1)), borderColor: "#34C759", backgroundColor: "rgba(52,199,89,0.12)", fill: true, pointRadius: 0 },
    ],
  };
});
const compoundData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: scenarioImpact.value.compound.map((c) => `Year ${c.year}`),
  datasets: [{ label: "Invested at 6%", data: scenarioImpact.value.compound.map((c) => c.value), backgroundColor: "#34C759", borderRadius: 4 }],
}));
const goalTimeline = computed(() => {
  const goal = Number(goalAmount.value);
  const current = Number(currentMonthlySavings.value);
  if (goal <= 0 || current <= 0) return null;
  const scenarioMonthly = current + scenarioImpact.value.savings / 12;
  return { baselineMonths: Math.ceil(goal / current), scenarioMonths: Math.ceil(goal / scenarioMonthly) };
});
const reverseSolver = computed(() => {
  const target = Number(targetSavings.value);
  if (target <= 0) return { rules: [] as ScenarioRule[], achieved: 0 };
  const rules: ScenarioRule[] = [];
  let remaining = target;
  for (const c of report.value.scenarios.categories) {
    if (remaining <= 0) break;
    const maxSavings = c.baselineAnnual * 0.5;
    const savings = Math.min(remaining, maxSavings);
    const multiplier = c.baselineAnnual > 0 ? 1 - savings / c.baselineAnnual : 1;
    rules.push({ category: c.category, type: "multiplier", value: Math.max(0.5, multiplier) });
    remaining -= savings;
  }
  return { rules, achieved: target - Math.max(0, remaining) };
});

function ruleText(rule: ScenarioRule): string {
  if (rule.type === "multiplier") return `${rule.category} ×${rule.value.toFixed(2)}`;
  if (rule.type === "cap-monthly") return `${rule.category} capped at ${money(rule.value)}/mo`;
  return `${rule.category} zero for ${rule.value} mo`;
}

function addRule(): void {
  if (!ruleCategory.value) return;
  const value = ruleType.value === "multiplier" ? Math.max(0, Math.min(100, ruleValue.value)) / 100 : Math.max(0, ruleValue.value);
  scenarioRules.value = [...scenarioRules.value, { category: ruleCategory.value, type: ruleType.value as ScenarioRuleType, value }];
}

function applyPreset(rules: ScenarioRule[]): void {
  scenarioRules.value = rules.map((r) => ({ ...r }));
}

function removeRule(idx: number): void {
  scenarioRules.value = scenarioRules.value.filter((_, i) => i !== idx);
}

function saveScenario(): void {
  const name = scenarioName.value.trim();
  if (!name || scenarioRules.value.length === 0) return;
  savedScenarios.value = [...savedScenarios.value.filter((s) => s.name !== name), { name, rules: scenarioRules.value.map((r) => ({ ...r })) }];
  scenarioName.value = "";
}

function loadScenario(s: SavedScenario): void {
  scenarioRules.value = s.rules.map((r) => ({ ...r }));
}
</script>

<template>
  <q-page class="q-pa-md">
    <div class="row items-center q-mb-xs">
      <q-btn flat round dense icon="arrow_back" aria-label="Back" class="q-mr-sm" @click="goBack" />
      <div class="text-h5 title-text">{{ metricTitle[kind] }}</div>
    </div>
    <div class="text-caption text-grey-6 q-mb-sm q-ml-xs">{{ rangeSub }}</div>

    <div class="metric-nav q-mb-sm">
      <button
        v-for="m in METRICS"
        :key="m.kind"
        type="button"
        class="metric-tab"
        :class="{ active: kind === m.kind }"
        @click="navigateMetric(m.kind)"
      >
        <q-icon :name="m.icon" size="16px" />
        <span>{{ m.label }}</span>
      </button>
    </div>

    <div v-if="!hasData" class="card q-pa-lg text-center text-grey-6">
      No true-spending transactions in this range. Widen the range or add non-transfer expenses.
    </div>

    <template v-else>
      <template v-if="kind === 'anomalies'">
        <div class="card q-pa-md q-mb-sm">
          <div class="section-head">
            <div>
              <div class="metric-label">Anomaly feed</div>
              <div class="text-caption text-grey-6">Newest first. Z-score is translated into a badge.</div>
            </div>
            <q-badge color="negative" :label="`${report.zScore.anomalies.length} flagged`" />
          </div>
          <div v-if="report.zScore.anomalies.length === 0" class="empty-line">No z-score anomalies in this range.</div>
          <div
            v-for="a in visibleAnomalies"
            :key="a.id"
            class="feed-row tappable"
            role="button"
            @click="selectedAnomalyId = a.id"
          >
            <span class="dot" :style="{ background: a.color }"></span>
            <div class="feed-main">
              <div><strong>{{ money(a.amount) }}</strong> on {{ fullDate(a.date) }} - {{ a.category }}</div>
              <div class="text-caption text-grey-6">{{ anomalyCopy(a) }}</div>
            </div>
            <q-badge :color="a.badge === 'Extreme' ? 'negative' : a.badge === 'Anomaly' ? 'orange' : 'primary'" :label="a.badge" />
          </div>
          <div v-if="report.zScore.anomalies.length > 8" class="feed-actions">
            <q-btn
              flat
              dense
              no-caps
              color="primary"
              :label="anomalyFeedExpanded ? 'Show less' : `Show ${Math.min(report.zScore.anomalies.length, 60)} rows`"
              @click="anomalyFeedExpanded = !anomalyFeedExpanded"
            />
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Anomaly rate over time</div>
          <div class="chart-box"><Line :data="anomalyRateData" :options="anomalyRateOptions" /></div>
          <div class="text-caption text-grey-6 q-mt-xs">Rising rate means spending is becoming less predictable before totals necessarily rise.</div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Category anomaly heatmap</div>
          <div v-if="report.zScore.heatmapCategories.length === 0" class="empty-line">No category/month anomaly clusters yet.</div>
          <div v-else class="heatmap" :style="{ '--cols': String(report.zScore.heatmapMonths.length) }">
            <div></div>
            <div v-for="m in report.zScore.heatmapMonths" :key="m" class="heat-head">{{ monthShort(m) }}</div>
            <template v-for="cat in report.zScore.heatmapCategories" :key="cat">
              <div class="heat-label">{{ cat }}</div>
              <div
                v-for="m in report.zScore.heatmapMonths"
                :key="`${cat}-${m}`"
                class="heat-cell"
                :style="heatStyle(heatCount(cat, m), maxAnomalyHeat)"
              >
                {{ heatCount(cat, m) || "" }}
              </div>
            </template>
          </div>
        </div>
      </template>

      <template v-else-if="kind === 'rolling'">
        <div class="card q-pa-md q-mb-sm">
          <div class="section-head">
            <div>
              <div class="metric-label">Contextual anomaly feed</div>
              <div class="text-caption text-grey-6">Compare historically unusual, recently unusual, or both.</div>
            </div>
            <q-btn-toggle
              v-model="rollingMode"
              dense
              unelevated
              toggle-color="primary"
              color="grey-3"
              text-color="grey-8"
              :options="[
                { label: 'Recent', value: 'rolling' },
                { label: 'Historical', value: 'historical' },
                { label: 'Both', value: 'both' },
              ]"
            />
          </div>
          <div v-if="comparisonAnomalies.length === 0" class="empty-line">No matching contextual anomalies.</div>
          <div v-for="r in visibleComparisonAnomalies" :key="r.txn.id" class="feed-row">
            <span class="dot" :style="{ background: r.txn.color }"></span>
            <div class="feed-main">
              <div><strong>{{ money(r.txn.amount) }}</strong> on {{ fullDate(r.txn.date) }} - {{ r.txn.category }}</div>
              <div class="text-caption text-grey-6">
                <q-badge v-if="r.rolling" color="primary" label="recent" class="q-mr-xs" />
                <q-badge v-if="r.historical" color="negative" label="historical" />
              </div>
            </div>
            <q-badge v-if="r.rolling && r.historical" color="negative" label="rare" />
          </div>
          <div v-if="comparisonAnomalies.length > 8" class="feed-actions">
            <q-btn
              flat
              dense
              no-caps
              color="primary"
              :label="rollingFeedExpanded ? 'Show less' : `Show ${Math.min(comparisonAnomalies.length, 60)} rows`"
              @click="rollingFeedExpanded = !rollingFeedExpanded"
            />
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <CategoryChipPicker
            v-model="rollingCategoryModel"
            :options="rollingCategoryOptions"
            label="Choose category"
            placeholder="Search categories..."
            :clearable="false"
            class="q-mb-sm"
          />
          <div class="metric-label q-mb-sm">Rolling median vs transactions</div>
          <div class="chart-box"><Line :data="rollingData" :options="rollingOptions" /></div>
          <div class="text-caption text-grey-6 q-mt-xs">Red dots are transactions that exceed the recent baseline or reactivate after 30+ quiet days.</div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Reactivation timeline</div>
          <div v-if="report.rolling.reactivations.length === 0" class="empty-line">No category returned after a 30+ day gap.</div>
          <div v-for="lane in report.rolling.reactivations.slice(0, 10)" :key="lane.category" class="timeline-lane">
            <div class="timeline-name"><span class="dot" :style="{ background: lane.color }"></span>{{ lane.category }}</div>
            <div class="timeline-track">
              <span
                v-for="p in lane.periods"
                :key="`${p.start}-${p.end}`"
                class="timeline-period"
                :style="{ left: laneLeft(p.startDay), width: laneWidth(p.startDay, p.endDay), background: lane.color }"
              ></span>
              <span
                v-for="m in lane.marks"
                :key="m.date"
                class="timeline-mark"
                :style="{ left: laneLeft(m.dayIndex) }"
                :title="`${m.gapDays} day gap`"
              ></span>
            </div>
          </div>
        </div>
      </template>

      <template v-else-if="kind === 'impulse'">
        <div class="card q-pa-md q-mb-sm">
          <div class="impulse-grid">
            <div>
              <div class="metric-label">Impulse rate</div>
              <div class="metric-value">{{ pct(report.impulse.rate) }}</div>
            </div>
            <div>
              <div class="metric-label">Impulse total</div>
              <div class="metric-value">{{ money(report.impulse.total) }}</div>
            </div>
            <div>
              <div class="metric-label">Trend</div>
              <div class="metric-value trend trend-value" :class="report.impulse.trend">
                <q-icon :name="impulseTrendIcon" size="24px" />
                <span>{{ report.impulse.trend }}</span>
              </div>
            </div>
          </div>
          <div class="tile-sub q-mt-sm">
            You made <strong>{{ report.impulse.count }}</strong> impulse purchases this month averaging <strong>{{ money(report.impulse.average) }}</strong>
            <template v-if="report.impulse.topCategories[0]"> - mostly {{ report.impulse.topCategories.slice(0, 2).map((c) => c.category).join(' and ') }}.</template>
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Impulse threshold</div>
          <q-slider v-model="impulseThreshold" :min="50" :max="2000" :step="50" label color="primary" />
          <CategoryChipPicker
            v-model="impulseCategoryModel"
            :options="impulseCategoryOptions"
            multiple
            label="Included discretionary categories"
            placeholder="Search discretionary categories..."
            :default-values="defaultImpulseCategories"
            class="q-mt-md"
          />
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Impulse rate over time</div>
          <div class="chart-box"><Bar :data="impulseMonthlyData" :options="impulseMonthlyOptions" /></div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Impulse category breakdown</div>
          <div class="chart-box"><Bar :data="impulseCategoryData" :options="horizontalBarOptions" /></div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Impulse by day and time</div>
          <div class="heatmap impulse-heat">
            <div></div>
            <div v-for="p in ['Night', 'Morning', 'Afternoon', 'Evening']" :key="p" class="heat-head">{{ p }}</div>
            <template v-for="w in report.impulse.weekday" :key="w.weekday">
              <div class="heat-label">{{ w.weekday.slice(0, 3) }}</div>
              <div
                v-for="cell in report.impulse.dayTime.filter((c) => c.weekday === w.weekday)"
                :key="`${cell.weekday}-${cell.period}`"
                class="heat-cell"
                :style="heatStyle(cell.count, maxImpulseHeat, '43,111,240')"
              >
                {{ cell.count || "" }}
              </div>
            </template>
          </div>
        </div>
      </template>

      <template v-else-if="kind === 'momentum'">
        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label">Momentum classification</div>
          <div class="metric-value">You're a {{ report.momentum.label }}</div>
          <div class="tile-sub q-mt-xs">
            Based on {{ report.momentum.events.length }} large purchases over {{ money(report.momentum.largeThreshold) }}.
            Your typical post-purchase week is {{ report.momentum.averageRatio.toFixed(2) }}x normal ({{ signedPct(report.momentum.changePct) }}).
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Momentum event timeline</div>
          <div v-if="report.momentum.events.length === 0" class="empty-line">No large-purchase events in this range.</div>
          <div v-for="e in report.momentum.events.slice(0, 12)" :key="e.id" class="event-strip tappable" @click="selectedMomentumId = e.id">
            <div class="event-meta"><span>{{ fullDate(e.date) }}</span><strong>{{ money(e.amount) }}</strong></div>
            <div class="event-bars">
              <span v-for="b in e.preBars" :key="b.date" class="mini-bar pre" :style="{ height: Math.max(3, Math.min(42, b.total / Math.max(e.amount, 1) * 42)) + 'px' }"></span>
              <span class="mini-bar purchase"></span>
              <span v-for="b in e.postBars" :key="b.date" class="mini-bar post" :class="{ hot: b.total > e.baselineWeek / 7 }" :style="{ height: Math.max(3, Math.min(42, b.total / Math.max(e.amount, 1) * 42)) + 'px' }"></span>
            </div>
            <q-badge :color="e.ratio >= 1 ? 'orange' : 'positive'" :label="`${e.ratio.toFixed(1)}x`" />
          </div>
        </div>

        <div class="row q-col-gutter-sm q-mb-sm">
          <div class="col-12 col-sm-6">
            <div class="card q-pa-md full-height">
              <div class="metric-label q-mb-sm">Momentum ratio distribution</div>
              <div class="chart-box chart-sm"><Bar :data="momentumBinData" :options="barOptions" /></div>
            </div>
          </div>
          <div class="col-12 col-sm-6">
            <div class="card q-pa-md full-height">
              <div class="metric-label q-mb-sm">Momentum by category</div>
              <div class="chart-box chart-sm"><Bar :data="momentumCategoryData" :options="horizontalBarOptions" /></div>
            </div>
          </div>
        </div>

        <div v-if="selectedMomentumEvent" class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">What triggered it?</div>
          <div class="rank-line"><span>Purchase</span><strong>{{ selectedMomentumEvent.category }} · {{ money(selectedMomentumEvent.amount) }}</strong></div>
          <div class="rank-line"><span>7 days before</span><strong>{{ money(selectedMomentumEvent.preTotal) }}</strong></div>
          <div class="rank-line"><span>7 days after</span><strong>{{ money(selectedMomentumEvent.postTotal) }}</strong></div>
          <div class="rank-line"><span>Momentum ratio</span><strong>{{ selectedMomentumEvent.ratio.toFixed(2) }}x</strong></div>
        </div>
      </template>

      <template v-else-if="kind === 'projection'">
        <div class="card q-pa-md q-mb-sm">
          <div class="section-head">
            <div>
              <div class="metric-label">Projection card</div>
              <div v-if="report.projection.nextMonth" class="metric-value">{{ money(report.projection.nextMonth.low) }} - {{ money(report.projection.nextMonth.high) }}</div>
              <div v-if="report.projection.nextMonth" class="tile-sub">Central estimate {{ money(report.projection.nextMonth.central) }} · {{ signedPct(report.projection.directionPct) }} vs 3-month average</div>
            </div>
            <q-btn-toggle v-model="projectionMethod" dense unelevated toggle-color="primary" color="grey-3" text-color="grey-8" :options="projectionMethodOptions" />
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Fan chart</div>
          <div class="chart-box"><Line :data="projectionFanData" :options="projectionOptions" /></div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Per-category projections</div>
          <div v-for="c in report.projection.byCategory.slice(0, 10)" :key="c.category" class="proj-row" :class="{ peak: c.exceedsRecentMax }">
            <span class="rank-name"><span class="dot" :style="{ background: c.color }"></span>{{ c.category }}</span>
            <span class="mini-spark"><i v-for="(v, i) in c.recent" :key="i" :style="{ height: Math.max(3, Math.min(28, v / Math.max(c.recentMax, 1) * 28)) + 'px' }"></i></span>
            <strong>{{ money(c.projected) }}</strong>
            <q-badge v-if="c.exceedsRecentMax" color="negative" label="new peak" />
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="section-head">
            <div>
              <div class="metric-label">Projection accuracy tracker</div>
              <div class="text-caption text-grey-6">Record forecasts here; they become comparable once actual months arrive.</div>
            </div>
            <q-btn dense no-caps color="primary" label="Record current" @click="recordProjection" />
          </div>
          <div v-if="projectionAccuracyRows.length === 0" class="empty-line">No completed recorded projections yet.</div>
          <div v-else class="chart-box chart-sm"><Bar :data="accuracyData" :options="barOptions" /></div>
        </div>
      </template>

      <template v-else-if="kind === 'year-end'">
        <div v-if="yearEnd" class="card q-pa-md q-mb-sm">
          <div class="year-card" :class="yearEnd.traffic">
            <div>
              <div class="metric-label">Year-end forecast</div>
              <div class="metric-value">{{ money(yearEnd.projectedAnnual) }}</div>
              <div class="tile-sub">At current pace, you'll end {{ yearEnd.year }} here. {{ pct(yearEnd.spentPctOfProjection) }} of projected annual has been spent (day {{ yearEnd.asOfDay }} of {{ yearEnd.daysInYear }}).</div>
            </div>
            <q-badge :color="yearEnd.traffic === 'green' ? 'positive' : yearEnd.traffic === 'amber' ? 'orange' : 'negative'" :label="yearEnd.traffic" />
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Budget overlay</div>
          <q-input v-model="budgetTarget" type="number" inputmode="decimal" dense outlined label="Annual spending target" prefix="₱" />
          <div v-if="budgetPlan" class="tile-sub q-mt-sm">
            Required monthly cap: <strong>{{ money(budgetPlan.monthlyCap) }}</strong>.
            <template v-if="budgetPlan.over">You'd need to cut spending {{ pct(budgetPlan.reductionPct) }} for the rest of the year.</template>
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">YTD pace line</div>
          <div class="chart-box"><Line :data="paceData" :options="projectionOptions" /></div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Year-end category projections</div>
          <div class="chart-box"><Bar :data="yearCategoryData" :options="horizontalBarOptions" /></div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Month-by-month remaining</div>
          <div class="chart-box"><Bar :data="remainingData" :options="impulseMonthlyOptions" /></div>
        </div>
      </template>

      <template v-else-if="kind === 'scenarios'">
        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Preset scenario cards</div>
          <div class="preset-grid">
            <button v-for="p in report.scenarios.presets" :key="p.name" type="button" class="preset-card" @click="applyPreset(p.rules)">
              <strong>{{ p.name }}</strong>
              <span>{{ p.description }}</span>
              <em>{{ money(p.impact.savings) }} savings</em>
            </button>
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Scenario builder</div>
          <div class="scenario-split q-mb-sm">
            <div><span>Baseline annual</span><strong>{{ money(scenarioImpact.baselineAnnual) }}</strong></div>
            <div><span>Scenario annual</span><strong>{{ money(scenarioImpact.scenarioAnnual) }}</strong></div>
            <div><span>Annual savings</span><strong class="text-positive">{{ money(scenarioImpact.savings) }}</strong></div>
          </div>
          <div class="chip-row q-mb-sm">
            <q-chip v-for="(r, i) in scenarioRules" :key="`${r.category}-${i}`" removable color="primary" text-color="white" @remove="removeRule(i)">{{ ruleText(r) }}</q-chip>
            <span v-if="scenarioRules.length === 0" class="text-caption text-grey-6">Apply a preset or add rules below.</span>
          </div>
          <div class="row q-col-gutter-sm">
            <div class="col-12 col-sm-4">
              <CategoryChipPicker
                v-model="ruleCategoryModel"
                :options="scenarioCategoryOptions"
                label="Category"
                placeholder="Search categories..."
                :clearable="false"
                class="scenario-cat-picker"
              />
            </div>
            <q-select v-model="ruleType" class="col-12 col-sm-4" :options="ruleTypeOptions" emit-value map-options dense outlined label="Rule" />
            <q-input v-model.number="ruleValue" class="col-8 col-sm-3" type="number" dense outlined :label="ruleType === 'multiplier' ? 'Percent' : ruleType === 'cap-monthly' ? 'Amount' : 'Months'" />
            <div class="col-4 col-sm-1"><q-btn color="primary" dense label="Add" class="full-width" @click="addRule" /></div>
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Scenario comparison bars</div>
          <div class="chart-box"><Bar :data="scenarioComparisonData" :options="horizontalBarOptions" /></div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Cumulative savings over time</div>
          <div class="chart-box"><Line :data="scenarioCumulativeData" :options="projectionOptions" /></div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Long-term impact projection</div>
          <div class="chart-box chart-sm"><Bar :data="compoundData" :options="barOptions" /></div>
          <div class="tile-sub q-mt-xs">Assumes annual savings are invested at 6% per year.</div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Goal timeline</div>
          <div class="row q-col-gutter-sm">
            <q-input v-model="goalAmount" class="col" type="number" dense outlined label="Savings goal" prefix="₱" />
            <q-input v-model="currentMonthlySavings" class="col" type="number" dense outlined label="Current monthly saving" prefix="₱" />
          </div>
          <div v-if="goalTimeline" class="tile-sub q-mt-sm">
            Baseline: {{ goalTimeline.baselineMonths }} months. Scenario: {{ goalTimeline.scenarioMonths }} months.
            <strong>{{ goalTimeline.baselineMonths - goalTimeline.scenarioMonths }} months sooner.</strong>
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Reverse solver</div>
          <q-input v-model="targetSavings" type="number" dense outlined label="I want to save per year" prefix="₱" />
          <div v-if="reverseSolver.rules.length" class="q-mt-sm">
            <div v-for="r in reverseSolver.rules" :key="`${r.category}-${r.value}`" class="rank-line"><span>{{ ruleText(r) }}</span><strong>{{ money((1 - r.value) * (report.scenarios.categories.find((c) => c.category === r.category)?.baselineAnnual ?? 0)) }}</strong></div>
            <q-btn dense no-caps color="primary" label="Apply proposal" class="q-mt-sm" @click="scenarioRules = reverseSolver.rules" />
          </div>
        </div>

        <div class="card q-pa-md q-mb-sm">
          <div class="metric-label q-mb-sm">Save scenarios</div>
          <div class="row q-col-gutter-sm">
            <q-input v-model="scenarioName" class="col" dense outlined label="Scenario name" />
            <div class="col-auto"><q-btn color="primary" dense no-caps label="Save" @click="saveScenario" /></div>
          </div>
          <div v-if="savedScenarios.length" class="q-mt-sm">
            <q-chip v-for="s in savedScenarios" :key="s.name" clickable @click="loadScenario(s)">{{ s.name }}</q-chip>
          </div>
        </div>
      </template>
    </template>

    <q-dialog :model-value="selectedAnomaly !== null" @update:model-value="selectedAnomalyId = null">
      <q-card v-if="selectedAnomaly" class="dialog-card">
        <q-card-section class="q-pb-none">
          <div class="text-h6">{{ money(selectedAnomaly.amount) }} vs typical {{ selectedAnomaly.category }}</div>
          <div class="text-caption text-grey-7">{{ anomalyCopy(selectedAnomaly) }}</div>
        </q-card-section>
        <q-card-section>
          <div class="chart-box chart-sm"><Bar :data="anomalyHistogram" :options="histogramOptions" /></div>
        </q-card-section>
        <q-card-actions align="right"><q-btn v-close-popup flat label="Close" /></q-card-actions>
      </q-card>
    </q-dialog>
  </q-page>
</template>

<style scoped>
.title-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.metric-nav {
  display: flex;
  gap: 6px;
  overflow-x: auto;
  padding-bottom: 3px;
}
.metric-tab {
  border: 0;
  border-radius: 999px;
  padding: 7px 10px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  background: #fff;
  color: #6b6b70;
  font-size: 12px;
  white-space: nowrap;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.06);
}
.metric-tab.active {
  background: #2b6ff0;
  color: #fff;
}
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 8px;
}
.chart-box {
  position: relative;
  height: 240px;
}
.chart-sm {
  height: 180px;
}
.full-height {
  height: 100%;
}
.tile-sub,
.empty-line {
  color: var(--ios-muted);
  font-size: 0.78rem;
}
.tappable {
  cursor: pointer;
}
.feed-row,
.proj-row,
.rank-line {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
  font-size: 13px;
}
.feed-row:first-of-type,
.proj-row:first-of-type,
.rank-line:first-of-type {
  border-top: none;
}
.feed-actions {
  display: flex;
  justify-content: center;
  padding-top: 6px;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
}
.feed-main,
.rank-name {
  min-width: 0;
  flex: 1;
}
.rank-name {
  display: flex;
  align-items: center;
  gap: 6px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rank-line {
  justify-content: space-between;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
}
.heatmap {
  display: grid;
  grid-template-columns: minmax(76px, 1.1fr) repeat(var(--cols, 6), minmax(42px, 1fr));
  gap: 4px;
  overflow-x: auto;
}
.impulse-heat {
  --cols: 4;
}
.heat-head,
.heat-label,
.heat-cell {
  font-size: 11px;
  border-radius: 6px;
  min-height: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.heat-label {
  justify-content: flex-start;
  color: #1c1c1e;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.heat-head {
  color: var(--ios-muted);
}
.heat-cell {
  color: #1c1c1e;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.timeline-lane {
  display: grid;
  grid-template-columns: 96px 1fr;
  gap: 8px;
  align-items: center;
  margin: 9px 0;
}
.timeline-name {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.timeline-track {
  position: relative;
  height: 16px;
  background: #f0f0f3;
  border-radius: 999px;
  overflow: hidden;
}
.timeline-period {
  position: absolute;
  top: 5px;
  height: 6px;
  border-radius: 999px;
  opacity: 0.7;
}
.timeline-mark {
  position: absolute;
  top: 2px;
  width: 10px;
  height: 10px;
  margin-left: -5px;
  border-radius: 50%;
  background: #ff3b30;
  border: 2px solid #fff;
}
.impulse-grid,
.scenario-split {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}
.trend.up {
  color: #b3261e;
}
.trend.down {
  color: #1e8e3e;
}
.trend.flat {
  color: #6b6b70;
}
.trend-value {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  text-transform: capitalize;
}
.event-strip {
  display: grid;
  grid-template-columns: 110px 1fr auto;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
}
.event-meta {
  display: flex;
  flex-direction: column;
  font-size: 11px;
}
.event-bars {
  display: flex;
  align-items: end;
  gap: 2px;
  height: 46px;
}
.mini-bar {
  width: 6px;
  min-height: 3px;
  border-radius: 3px 3px 0 0;
  background: #c7c7cc;
}
.mini-bar.purchase {
  height: 44px;
  background: #ff3b30;
}
.mini-bar.post {
  background: #34c759;
}
.mini-bar.post.hot {
  background: #ff9500;
}
.proj-row.peak {
  background: rgba(255, 59, 48, 0.06);
  border-radius: 8px;
  padding-left: 6px;
  padding-right: 6px;
}
.mini-spark {
  display: flex;
  align-items: end;
  gap: 2px;
  height: 30px;
  width: 54px;
}
.mini-spark i {
  display: block;
  width: 5px;
  border-radius: 3px 3px 0 0;
  background: #d1d1d6;
}
.year-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  border-left: 5px solid #ff9500;
  padding-left: 10px;
}
.year-card.green {
  border-left-color: #34c759;
}
.year-card.red {
  border-left-color: #ff3b30;
}
.preset-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 8px;
}
.preset-card {
  border: 1px solid rgba(0, 0, 0, 0.08);
  border-radius: 12px;
  background: #fff;
  text-align: left;
  padding: 10px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-height: 112px;
}
.preset-card span {
  color: var(--ios-muted);
  font-size: 12px;
  flex: 1;
}
.preset-card em {
  color: #1e8e3e;
  font-style: normal;
  font-weight: 700;
  font-size: 12px;
}
.chip-row {
  min-height: 32px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}
.dialog-card {
  width: 100%;
  max-width: 520px;
}
@media (max-width: 520px) {
  .impulse-grid,
  .scenario-split {
    grid-template-columns: 1fr;
  }
  .event-strip {
    grid-template-columns: 1fr;
  }
}
</style>
