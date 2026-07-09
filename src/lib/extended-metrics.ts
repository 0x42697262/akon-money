import type { ExpenseRecord } from "./api";
import { normalize, percentile, type Txn } from "./analytics";

const DAY_MS = 86_400_000;
const ANOMALY_BASELINE_PCT = 5;
const MOMENTUM_LARGE_FLOOR = 2_000;
const COMPOUND_RATE = 0.06;

export type ProjectionMethod = "trailing" | "linear" | "weighted";
export type AnomalyBadge = "Notable" | "Anomaly" | "Extreme";
export type TrafficLight = "green" | "amber" | "red";

export interface MetricLinkInsight {
  metric: "anomalies" | "rolling" | "impulse" | "momentum" | "projection" | "year-end" | "scenarios";
  text: string;
}

export interface ExtendedMetricsOptions {
  impulseThreshold?: number;
  impulseCategories?: string[];
  projectionMethod?: ProjectionMethod;
}

export interface ZScoreAnomaly {
  id: number;
  date: string;
  dayIndex: number;
  amount: number;
  category: string;
  color: string;
  z: number;
  badge: AnomalyBadge;
  mean: number;
  median: number;
  std: number;
  multipleOfMedian: number | null;
}

export interface MonthlyAnomalyRate {
  month: string;
  flagged: number;
  total: number;
  rate: number;
}

export interface HeatmapCell {
  category: string;
  month: string;
  count: number;
}

export interface ZScoreReport {
  anomalies: ZScoreAnomaly[];
  monthlyRates: MonthlyAnomalyRate[];
  heatmapMonths: string[];
  heatmapCategories: string[];
  heatmap: HeatmapCell[];
  baselinePct: number;
}

export interface RollingPoint {
  id: number;
  date: string;
  dayIndex: number;
  amount: number;
  rollingMedian: number;
  last30Max: number;
  isFlagged: boolean;
}

export interface RollingAnomaly {
  id: number;
  date: string;
  dayIndex: number;
  amount: number;
  category: string;
  color: string;
  rollingMedian: number;
  last30Max: number;
  gapDays: number | null;
  ratioToMedian: number | null;
  ratioToMax: number | null;
  flagsBoth: boolean;
  label: "Fresh return" | "Spike" | "Fresh spike";
}

export interface ReactivationPeriod {
  start: string;
  end: string;
  startDay: number;
  endDay: number;
}

export interface ReactivationLane {
  category: string;
  color: string;
  periods: ReactivationPeriod[];
  marks: { date: string; dayIndex: number; gapDays: number }[];
}

export interface RollingReport {
  anomalies: RollingAnomaly[];
  categories: string[];
  seriesByCategory: Record<string, RollingPoint[]>;
  reactivations: ReactivationLane[];
  minDay: number;
  maxDay: number;
}

export interface ImpulseCategory {
  category: string;
  color: string;
  count: number;
  total: number;
  defaultIncluded: boolean;
}

export interface ImpulseMonthly {
  month: string;
  impulseCount: number;
  totalCount: number;
  impulseTotal: number;
  rate: number;
}

export interface ImpulseHeatCell {
  weekday: string;
  period: string;
  count: number;
  total: number;
}

export interface ImpulseReport {
  defaultThreshold: number;
  threshold: number;
  availableCategories: ImpulseCategory[];
  activeCategories: string[];
  currentMonth: string;
  rate: number;
  total: number;
  count: number;
  average: number;
  trend: "up" | "down" | "flat";
  trendDeltaPct: number;
  topCategories: ImpulseCategory[];
  monthly: ImpulseMonthly[];
  weekday: { weekday: string; count: number; total: number }[];
  dayTime: ImpulseHeatCell[];
}

export interface MomentumBar {
  date: string;
  total: number;
}

export interface MomentumEvent {
  id: number;
  date: string;
  dayIndex: number;
  amount: number;
  category: string;
  color: string;
  preTotal: number;
  postTotal: number;
  baselineWeek: number;
  ratio: number;
  preBars: MomentumBar[];
  postBars: MomentumBar[];
}

export interface MomentumCategory {
  category: string;
  color: string;
  count: number;
  averageRatio: number;
}

export interface MomentumReport {
  label: "restraint spender" | "neutral spender" | "momentum spender";
  averageRatio: number;
  changePct: number;
  largeThreshold: number;
  normalWeek: number;
  events: MomentumEvent[];
  ratioBins: { label: string; count: number }[];
  byCategory: MomentumCategory[];
}

export interface MonthlyTotal {
  month: string;
  total: number;
}

export interface ProjectionPoint {
  month: string;
  central: number;
  low: number;
  high: number;
}

export interface CategoryProjection {
  category: string;
  color: string;
  recent: number[];
  projected: number;
  recentMax: number;
  exceedsRecentMax: boolean;
}

export interface ProjectionReport {
  method: ProjectionMethod;
  actual: MonthlyTotal[];
  forecast: ProjectionPoint[];
  nextMonth: ProjectionPoint | null;
  threeMonthAverage: number;
  directionPct: number;
  byCategory: CategoryProjection[];
}

export interface PacePoint {
  label: string;
  current: number | null;
  prior: number | null;
  projection: number | null;
}

export interface YearEndCategoryProjection {
  category: string;
  color: string;
  projectedAnnual: number;
  priorAnnual: number;
  growthPct: number | null;
  beatPrior: boolean;
}

export interface RemainingMonth {
  month: string;
  actual: number | null;
  projected: number | null;
}

export interface YearEndReport {
  year: number;
  asOfDate: string;
  asOfDay: number;
  daysInYear: number;
  ytd: number;
  projectedAnnual: number;
  spentPctOfProjection: number;
  priorYearAnnual: number;
  traffic: TrafficLight;
  dailyRunRate: number;
  monthlyRunRate: number;
  pace: PacePoint[];
  categories: YearEndCategoryProjection[];
  remainingMonths: RemainingMonth[];
}

export type ScenarioRuleType = "multiplier" | "cap-monthly" | "zero-months";

export interface ScenarioRule {
  category: string;
  type: ScenarioRuleType;
  value: number;
}

export interface ScenarioCategory {
  category: string;
  color: string;
  baselineMonthly: number;
  baselineAnnual: number;
  medianMonthly: number;
  priorAnnual: number;
}

export interface ScenarioImpactCategory {
  category: string;
  color: string;
  baselineAnnual: number;
  scenarioAnnual: number;
  savings: number;
}

export interface ScenarioImpact {
  baselineAnnual: number;
  scenarioAnnual: number;
  savings: number;
  categories: ScenarioImpactCategory[];
  compound: { year: number; value: number }[];
}

export interface ScenarioPreset {
  name: string;
  description: string;
  rules: ScenarioRule[];
  impact: ScenarioImpact;
}

export interface ScenarioReport {
  categories: ScenarioCategory[];
  baselineAnnual: number;
  priorAnnual: number;
  presets: ScenarioPreset[];
}

export interface ExtendedMetricsReport {
  transactions: Txn[];
  zScore: ZScoreReport;
  rolling: RollingReport;
  impulse: ImpulseReport;
  momentum: MomentumReport;
  projection: ProjectionReport;
  yearEnd: YearEndReport | null;
  scenarios: ScenarioReport;
  insights: MetricLinkInsight[];
}

function trueSpendingTxns(records: ExpenseRecord[]): Txn[] {
  return normalize(records).filter((t) => t.isSpending);
}

function sum(xs: readonly number[]): number {
  return xs.reduce((a, b) => a + b, 0);
}

function mean(xs: readonly number[]): number {
  return xs.length ? sum(xs) / xs.length : 0;
}

function stdPop(xs: readonly number[]): number {
  if (xs.length === 0) return 0;
  const mu = mean(xs);
  return Math.sqrt(mean(xs.map((x) => (x - mu) ** 2)));
}

function median(xs: readonly number[]): number {
  return percentile([...xs], 50);
}

function pad(n: number): string {
  return String(n).padStart(2, "0");
}

function monthKey(t: Txn): string {
  return t.date.slice(0, 7);
}

function monthIndex(key: string): number {
  const [y, m] = key.split("-").map(Number);
  return y * 12 + (m - 1);
}

function monthFromIndex(idx: number): string {
  return `${Math.floor(idx / 12)}-${pad((idx % 12) + 1)}`;
}

function addMonths(key: string, n: number): string {
  return monthFromIndex(monthIndex(key) + n);
}

function monthUniverse(txns: readonly Txn[]): string[] {
  if (txns.length === 0) return [];
  const start = monthIndex(monthKey(txns[0]));
  const end = monthIndex(monthKey(txns[txns.length - 1]));
  const out: string[] = [];
  for (let i = start; i <= end; i++) out.push(monthFromIndex(i));
  return out;
}

function isoFromDayIndex(idx: number): string {
  const dt = new Date(idx * DAY_MS);
  return `${dt.getUTCFullYear()}-${pad(dt.getUTCMonth() + 1)}-${pad(dt.getUTCDate())}`;
}

function dayIndexOf(date: string): number {
  const [y, m, d] = date.split("-").map(Number);
  return Math.floor(Date.UTC(y, m - 1, d) / DAY_MS);
}

function weekdayOf(date: string): string {
  const [y, m, d] = date.split("-").map(Number);
  return WEEKDAYS[(new Date(Date.UTC(y, m - 1, d)).getUTCDay() + 6) % 7];
}

function daysInYear(year: number): number {
  const start = new Date(Date.UTC(year, 0, 1)).getTime();
  const end = new Date(Date.UTC(year + 1, 0, 1)).getTime();
  return end - start === 366 * DAY_MS ? 366 : 365;
}

function dayOfYear(date: string): number {
  const [y, m, d] = date.split("-").map(Number);
  return Math.floor((Date.UTC(y, m - 1, d) - Date.UTC(y, 0, 1)) / DAY_MS) + 1;
}

function monthEndDay(year: number, month: number): number {
  return new Date(year, month, 0).getDate();
}

function badgeForZ(z: number): AnomalyBadge {
  if (z >= 5) return "Extreme";
  if (z >= 3) return "Anomaly";
  return "Notable";
}

function colorByCategory(txns: readonly Txn[]): Record<string, string> {
  const out: Record<string, string> = {};
  for (const t of txns) out[t.category] = out[t.category] || t.color;
  return out;
}

function groupTxnsByCategory(txns: readonly Txn[]): Map<string, Txn[]> {
  const byCat = new Map<string, Txn[]>();
  for (const t of txns) {
    const list = byCat.get(t.category) ?? [];
    list.push(t);
    byCat.set(t.category, list);
  }
  return byCat;
}

function zScoreReport(txns: readonly Txn[]): ZScoreReport {
  const byCat = groupTxnsByCategory(txns);
  const anomalies: ZScoreAnomaly[] = [];
  for (const [category, rows] of byCat) {
    if (rows.length < 3) continue;
    const amounts = rows.map((r) => r.amount);
    const mu = mean(amounts);
    const sigma = stdPop(amounts);
    const med = median(amounts);
    for (const t of rows) {
      const z = sigma === 0 ? 0 : (t.amount - mu) / sigma;
      if (z <= 2) continue;
      anomalies.push({
        id: t.id,
        date: t.date,
        dayIndex: t.dayIndex,
        amount: t.amount,
        category,
        color: t.color,
        z,
        badge: badgeForZ(z),
        mean: mu,
        median: med,
        std: sigma,
        multipleOfMedian: med > 0 ? t.amount / med : null,
      });
    }
  }
  anomalies.sort((a, b) => b.dayIndex - a.dayIndex || b.id - a.id);

  const months = monthUniverse(txns);
  const totalByMonth = new Map<string, number>();
  for (const t of txns) totalByMonth.set(monthKey(t), (totalByMonth.get(monthKey(t)) ?? 0) + 1);
  const flaggedByMonth = new Map<string, number>();
  const heatCounts = new Map<string, number>();
  const categoryCounts = new Map<string, number>();
  for (const a of anomalies) {
    const m = a.date.slice(0, 7);
    flaggedByMonth.set(m, (flaggedByMonth.get(m) ?? 0) + 1);
    const heatKey = `${a.category}\u0000${m}`;
    heatCounts.set(heatKey, (heatCounts.get(heatKey) ?? 0) + 1);
    categoryCounts.set(a.category, (categoryCounts.get(a.category) ?? 0) + 1);
  }

  const heatmapCategories = [...categoryCounts.entries()].sort((a, b) => b[1] - a[1]).map(([c]) => c).slice(0, 10);
  const heatmap = heatmapCategories.flatMap((category) =>
    months.map((month) => ({ category, month, count: heatCounts.get(`${category}\u0000${month}`) ?? 0 }))
  );

  return {
    anomalies,
    monthlyRates: months.map((month) => {
      const total = totalByMonth.get(month) ?? 0;
      const flagged = flaggedByMonth.get(month) ?? 0;
      return { month, flagged, total, rate: total ? (flagged / total) * 100 : 0 };
    }),
    heatmapMonths: months,
    heatmapCategories,
    heatmap,
    baselinePct: ANOMALY_BASELINE_PCT,
  };
}

function rollingReport(txns: readonly Txn[]): RollingReport {
  const byCat = groupTxnsByCategory(txns);
  const anomalies: RollingAnomaly[] = [];
  const seriesByCategory: Record<string, RollingPoint[]> = {};
  const reactivations: ReactivationLane[] = [];
  const minDay = txns[0]?.dayIndex ?? 0;
  const maxDay = txns[txns.length - 1]?.dayIndex ?? minDay;

  for (const [category, rows] of byCat) {
    const sorted = [...rows].sort((a, b) => a.dayIndex - b.dayIndex || a.id - b.id);
    const points: RollingPoint[] = [];
    const lane: ReactivationLane = { category, color: sorted[0]?.color ?? "#8E8E93", periods: [], marks: [] };
    let periodStart = sorted[0]?.dayIndex ?? 0;
    const history: Txn[] = [];
    let recentStart = 0;

    for (let i = 0; i < sorted.length; i++) {
      const t = sorted[i];
      while (recentStart < history.length && history[recentStart].dayIndex < t.dayIndex - 30) recentStart += 1;
      const last30 = history.slice(recentStart);
      const rollingMedian = last30.length ? median(last30.map((p) => p.amount)) : median(history.map((p) => p.amount));
      const last30Max = Math.max(0, ...last30.map((p) => p.amount));
      const prev = sorted[i - 1];
      const gapDays = prev ? t.dayIndex - prev.dayIndex : null;
      const freshReturn = gapDays !== null && gapDays >= 30;
      const medianSpike = rollingMedian > 0 && t.amount >= rollingMedian * 3;
      const maxSpike = last30Max > 0 && t.amount >= last30Max * 3;
      const isFlagged = freshReturn || medianSpike || maxSpike;

      if (prev && gapDays !== null && gapDays >= 30) {
        lane.periods.push({ start: isoFromDayIndex(periodStart), end: prev.date, startDay: periodStart, endDay: prev.dayIndex });
        lane.marks.push({ date: t.date, dayIndex: t.dayIndex, gapDays });
        periodStart = t.dayIndex;
      }

      points.push({ id: t.id, date: t.date, dayIndex: t.dayIndex, amount: t.amount, rollingMedian, last30Max, isFlagged });
      if (isFlagged) {
        anomalies.push({
          id: t.id,
          date: t.date,
          dayIndex: t.dayIndex,
          amount: t.amount,
          category,
          color: t.color,
          rollingMedian,
          last30Max,
          gapDays,
          ratioToMedian: rollingMedian > 0 ? t.amount / rollingMedian : null,
          ratioToMax: last30Max > 0 ? t.amount / last30Max : null,
          flagsBoth: freshReturn && (medianSpike || maxSpike),
          label: freshReturn && (medianSpike || maxSpike) ? "Fresh spike" : freshReturn ? "Fresh return" : "Spike",
        });
      }
      history.push(t);
    }

    if (sorted.length) {
      const last = sorted[sorted.length - 1];
      lane.periods.push({ start: isoFromDayIndex(periodStart), end: last.date, startDay: periodStart, endDay: last.dayIndex });
    }
    seriesByCategory[category] = points;
    if (lane.marks.length > 0) reactivations.push(lane);
  }

  anomalies.sort((a, b) => b.dayIndex - a.dayIndex || b.id - a.id);
  const categories = [...byCat.entries()].sort((a, b) => b[1].length - a[1].length).map(([c]) => c);
  reactivations.sort((a, b) => b.marks.length - a.marks.length || a.category.localeCompare(b.category));
  return { anomalies, categories, seriesByCategory, reactivations, minDay, maxDay };
}

const WEEKDAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];
const PERIODS = ["Night", "Morning", "Afternoon", "Evening"];

function periodOfHour(hour: number): string {
  if (hour < 6) return "Night";
  if (hour < 12) return "Morning";
  if (hour < 18) return "Afternoon";
  return "Evening";
}

function defaultImpulseThreshold(txns: readonly Txn[]): number {
  const p35 = percentile(txns.map((t) => t.amount), 35);
  if (!p35) return 100;
  return Math.max(50, Math.min(1_000, Math.round(p35 / 50) * 50));
}

function isDefaultDiscretionary(category: string): boolean {
  return !/(rent|mortgage|electric|water|internet|insurance|tax|loan|debt|tuition|bank|atm|bill|utility|utilities|salary|payroll)/i.test(category);
}

function impulseReport(records: readonly ExpenseRecord[], txns: readonly Txn[], options: ExtendedMetricsOptions): ImpulseReport {
  const threshold = options.impulseThreshold ?? defaultImpulseThreshold(txns);
  const colorOf = colorByCategory(txns);
  const totals = new Map<string, { count: number; total: number }>();
  for (const t of txns) {
    const row = totals.get(t.category) ?? { count: 0, total: 0 };
    row.count += 1;
    row.total += t.amount;
    totals.set(t.category, row);
  }
  const availableCategories = [...totals.entries()]
    .map(([category, v]) => ({ category, color: colorOf[category] ?? "#8E8E93", count: v.count, total: v.total, defaultIncluded: isDefaultDiscretionary(category) }))
    .sort((a, b) => b.count - a.count || b.total - a.total);
  const activeCategories = options.impulseCategories?.length
    ? options.impulseCategories
    : availableCategories.filter((c) => c.defaultIncluded).map((c) => c.category);
  const activeSet = new Set(activeCategories);
  const rawById = new Map(records.map((e) => [e.id, e]));
  const months = monthUniverse(txns);
  const currentMonth = months[months.length - 1] ?? "";
  const impulseTxns = txns.filter((t) => t.amount <= threshold && activeSet.has(t.category));
  const impulseIds = new Set(impulseTxns.map((t) => t.id));

  const monthly = months.map((month) => {
    const all = txns.filter((t) => monthKey(t) === month);
    const impulses = all.filter((t) => impulseIds.has(t.id));
    const impulseTotal = sum(impulses.map((t) => t.amount));
    return { month, impulseCount: impulses.length, totalCount: all.length, impulseTotal, rate: all.length ? (impulses.length / all.length) * 100 : 0 };
  });
  const current = monthly[monthly.length - 1] ?? { month: "", impulseCount: 0, totalCount: 0, impulseTotal: 0, rate: 0 };
  const previous = monthly[monthly.length - 2] ?? current;
  const trendDeltaPct = current.rate - previous.rate;
  const trend = Math.abs(trendDeltaPct) < 1 ? "flat" : trendDeltaPct > 0 ? "up" : "down";

  const byCat = new Map<string, ImpulseCategory>();
  const currentImpulseTxns = impulseTxns.filter((t) => monthKey(t) === currentMonth);
  for (const t of currentImpulseTxns) {
    const row = byCat.get(t.category) ?? { category: t.category, color: t.color, count: 0, total: 0, defaultIncluded: isDefaultDiscretionary(t.category) };
    row.count += 1;
    row.total += t.amount;
    byCat.set(t.category, row);
  }

  const weekdayMap = new Map<string, { count: number; total: number }>();
  const heatMap = new Map<string, { count: number; total: number }>();
  for (const t of impulseTxns) {
    const raw = rawById.get(t.id);
    const weekday = weekdayOf(t.date);
    const hour = raw ? new Date(raw.spent_at).getHours() : 12;
    const period = periodOfHour(hour);
    const w = weekdayMap.get(weekday) ?? { count: 0, total: 0 };
    w.count += 1;
    w.total += t.amount;
    weekdayMap.set(weekday, w);
    const key = `${weekday}\u0000${period}`;
    const h = heatMap.get(key) ?? { count: 0, total: 0 };
    h.count += 1;
    h.total += t.amount;
    heatMap.set(key, h);
  }

  return {
    defaultThreshold: defaultImpulseThreshold(txns),
    threshold,
    availableCategories,
    activeCategories,
    currentMonth,
    rate: current.rate,
    total: current.impulseTotal,
    count: current.impulseCount,
    average: current.impulseCount ? current.impulseTotal / current.impulseCount : 0,
    trend,
    trendDeltaPct,
    topCategories: [...byCat.values()].sort((a, b) => b.count - a.count || b.total - a.total),
    monthly,
    weekday: WEEKDAYS.map((weekday) => ({ weekday, count: weekdayMap.get(weekday)?.count ?? 0, total: weekdayMap.get(weekday)?.total ?? 0 })),
    dayTime: WEEKDAYS.flatMap((weekday) =>
      PERIODS.map((period) => ({ weekday, period, count: heatMap.get(`${weekday}\u0000${period}`)?.count ?? 0, total: heatMap.get(`${weekday}\u0000${period}`)?.total ?? 0 }))
    ),
  };
}

function dailyTotals(txns: readonly Txn[]): Map<number, number> {
  const totals = new Map<number, number>();
  for (const t of txns) totals.set(t.dayIndex, (totals.get(t.dayIndex) ?? 0) + t.amount);
  return totals;
}

function sumDayRange(totals: Map<number, number>, start: number, end: number): number {
  let total = 0;
  for (let day = start; day <= end; day++) total += totals.get(day) ?? 0;
  return total;
}

function barsForRange(totals: Map<number, number>, start: number, end: number): MomentumBar[] {
  const out: MomentumBar[] = [];
  for (let day = start; day <= end; day++) out.push({ date: isoFromDayIndex(day), total: totals.get(day) ?? 0 });
  return out;
}

function momentumReport(txns: readonly Txn[]): MomentumReport {
  const amounts = txns.map((t) => t.amount);
  const largeThreshold = Math.max(MOMENTUM_LARGE_FLOOR, percentile(amounts, 90));
  const totals = dailyTotals(txns);
  const firstDay = txns[0]?.dayIndex ?? 0;
  const lastDay = txns[txns.length - 1]?.dayIndex ?? firstDay;
  const rangeDays = Math.max(1, lastDay - firstDay + 1);
  const normalWeek = (sum(amounts) / rangeDays) * 7;
  const events = txns
    .filter((t) => t.amount >= largeThreshold)
    .map((t) => {
      const preTotal = sumDayRange(totals, t.dayIndex - 7, t.dayIndex - 1);
      const postTotal = sumDayRange(totals, t.dayIndex + 1, t.dayIndex + 7);
      const baselineWeek = normalWeek || preTotal || 1;
      return {
        id: t.id,
        date: t.date,
        dayIndex: t.dayIndex,
        amount: t.amount,
        category: t.category,
        color: t.color,
        preTotal,
        postTotal,
        baselineWeek,
        ratio: postTotal / baselineWeek,
        preBars: barsForRange(totals, t.dayIndex - 7, t.dayIndex - 1),
        postBars: barsForRange(totals, t.dayIndex + 1, t.dayIndex + 7),
      };
    })
    .sort((a, b) => b.dayIndex - a.dayIndex || b.id - a.id);

  const averageRatio = events.length ? mean(events.map((e) => e.ratio)) : 1;
  const label = averageRatio >= 1.15 ? "momentum spender" : averageRatio <= 0.85 ? "restraint spender" : "neutral spender";
  const byCatMap = new Map<string, { color: string; ratios: number[] }>();
  for (const e of events) {
    const row = byCatMap.get(e.category) ?? { color: e.color, ratios: [] };
    row.ratios.push(e.ratio);
    byCatMap.set(e.category, row);
  }
  const bins = [
    { label: "<0.5x", min: -Infinity, max: 0.5 },
    { label: "0.5-0.8x", min: 0.5, max: 0.8 },
    { label: "0.8-1.0x", min: 0.8, max: 1 },
    { label: "1.0-1.5x", min: 1, max: 1.5 },
    { label: "1.5-2.0x", min: 1.5, max: 2 },
    { label: ">2.0x", min: 2, max: Infinity },
  ];

  return {
    label,
    averageRatio,
    changePct: (averageRatio - 1) * 100,
    largeThreshold,
    normalWeek,
    events,
    ratioBins: bins.map((b) => ({ label: b.label, count: events.filter((e) => e.ratio >= b.min && e.ratio < b.max).length })),
    byCategory: [...byCatMap.entries()]
      .map(([category, row]) => ({ category, color: row.color, count: row.ratios.length, averageRatio: mean(row.ratios) }))
      .sort((a, b) => b.averageRatio - a.averageRatio),
  };
}

function monthlyTotals(txns: readonly Txn[]): MonthlyTotal[] {
  const months = monthUniverse(txns);
  const map = new Map(months.map((m) => [m, 0]));
  for (const t of txns) map.set(monthKey(t), (map.get(monthKey(t)) ?? 0) + t.amount);
  return months.map((month) => ({ month, total: map.get(month) ?? 0 }));
}

function projectValues(values: readonly number[], method: ProjectionMethod, horizon: number): ProjectionPoint[] {
  if (values.length === 0) return [];
  const recent = values.slice(-Math.min(6, values.length));
  const volatility = stdPop(recent) || mean(recent) * 0.15;
  const slope = linearSlope(values);
  const last = values[values.length - 1];
  const trailing = mean(values.slice(-Math.min(3, values.length)));
  const weighted = weightedAverage(values.slice(-Math.min(6, values.length)));
  const out: ProjectionPoint[] = [];
  for (let i = 1; i <= horizon; i++) {
    let central = trailing;
    if (method === "linear") central = last + slope * i;
    if (method === "weighted") central = weighted;
    central = Math.max(0, central);
    const band = volatility * Math.sqrt(i);
    out.push({ month: "", central, low: Math.max(0, central - band), high: central + band });
  }
  return out;
}

function weightedAverage(values: readonly number[]): number {
  let num = 0;
  let den = 0;
  for (let i = 0; i < values.length; i++) {
    const w = i + 1;
    num += values[i] * w;
    den += w;
  }
  return den ? num / den : 0;
}

function linearSlope(values: readonly number[]): number {
  const n = values.length;
  if (n < 2) return 0;
  const xbar = (n - 1) / 2;
  const ybar = mean(values);
  let num = 0;
  let den = 0;
  for (let i = 0; i < n; i++) {
    num += (i - xbar) * (values[i] - ybar);
    den += (i - xbar) ** 2;
  }
  return den ? num / den : 0;
}

function projectionReport(txns: readonly Txn[], method: ProjectionMethod): ProjectionReport {
  const actual = monthlyTotals(txns);
  if (actual.length === 0) {
    return { method, actual, forecast: [], nextMonth: null, threeMonthAverage: 0, directionPct: 0, byCategory: [] };
  }
  const lastMonth = actual[actual.length - 1].month;
  const forecast = projectValues(actual.map((m) => m.total), method, 3).map((p, i) => ({ ...p, month: addMonths(lastMonth, i + 1) }));
  const nextMonth = forecast[0] ?? null;
  const threeMonthAverage = mean(actual.slice(-Math.min(3, actual.length)).map((m) => m.total));
  const byCat = groupTxnsByCategory(txns);
  const months = actual.map((m) => m.month);
  const monthPos = new Map(months.map((m, i) => [m, i]));
  const byCategory: CategoryProjection[] = [];
  for (const [category, rows] of byCat) {
    const values = new Array(months.length).fill(0);
    for (const t of rows) {
      const i = monthPos.get(monthKey(t));
      if (i !== undefined) values[i] += t.amount;
    }
    const projected = projectValues(values, method, 1)[0]?.central ?? 0;
    const recent = values.slice(-Math.min(6, values.length));
    const recentMax = Math.max(0, ...recent);
    byCategory.push({ category, color: rows[0]?.color ?? "#8E8E93", recent, projected, recentMax, exceedsRecentMax: projected > recentMax && recentMax > 0 });
  }
  byCategory.sort((a, b) => b.projected - a.projected);
  return {
    method,
    actual,
    forecast,
    nextMonth,
    threeMonthAverage,
    directionPct: threeMonthAverage ? ((nextMonth?.central ?? 0) - threeMonthAverage) / threeMonthAverage * 100 : 0,
    byCategory,
  };
}

function cumulativeByDay(txns: readonly Txn[], year: number, maxDay: number): number[] {
  const daily = new Array(maxDay + 1).fill(0);
  for (const t of txns) {
    if (Number(t.date.slice(0, 4)) !== year) continue;
    const day = dayOfYear(t.date);
    if (day <= maxDay) daily[day] += t.amount;
  }
  let run = 0;
  return daily.map((v) => (run += v));
}

function yearEndReport(txns: readonly Txn[]): YearEndReport | null {
  if (txns.length === 0) return null;
  const latestDate = txns[txns.length - 1].date;
  const year = Number(latestDate.slice(0, 4));
  const asOfDay = dayOfYear(latestDate);
  const yearDays = daysInYear(year);
  const ytd = sum(txns.filter((t) => Number(t.date.slice(0, 4)) === year && t.dayIndex <= dayIndexOf(latestDate)).map((t) => t.amount));
  const priorYearAnnual = sum(txns.filter((t) => Number(t.date.slice(0, 4)) === year - 1).map((t) => t.amount));
  const dailyRunRate = asOfDay ? ytd / asOfDay : 0;
  const projectedAnnual = dailyRunRate * yearDays;
  const traffic: TrafficLight = priorYearAnnual === 0 ? "amber" : projectedAnnual < priorYearAnnual * 0.95 ? "green" : projectedAnnual <= priorYearAnnual * 1.1 ? "amber" : "red";
  const currentCum = cumulativeByDay(txns, year, asOfDay);
  const priorCum = cumulativeByDay(txns, year - 1, yearDays);
  const pace: PacePoint[] = [];
  for (let day = 1; day <= yearDays; day += 7) {
    const projection = day >= asOfDay ? ytd + dailyRunRate * (day - asOfDay) : null;
    pace.push({
      label: String(day),
      current: day <= asOfDay ? currentCum[day] ?? 0 : null,
      prior: priorCum[day] ?? null,
      projection,
    });
  }
  if (pace[pace.length - 1]?.label !== String(yearDays)) {
    pace.push({ label: String(yearDays), current: null, prior: priorCum[yearDays] ?? null, projection: projectedAnnual });
  }

  const byCat = groupTxnsByCategory(txns);
  const categories: YearEndCategoryProjection[] = [];
  for (const [category, rows] of byCat) {
    const ytdCat = sum(rows.filter((t) => Number(t.date.slice(0, 4)) === year).map((t) => t.amount));
    if (ytdCat === 0) continue;
    const projected = (ytdCat / asOfDay) * yearDays;
    const prior = sum(rows.filter((t) => Number(t.date.slice(0, 4)) === year - 1).map((t) => t.amount));
    categories.push({
      category,
      color: rows[0]?.color ?? "#8E8E93",
      projectedAnnual: projected,
      priorAnnual: prior,
      growthPct: prior ? ((projected - prior) / prior) * 100 : null,
      beatPrior: prior > 0 && projected > prior,
    });
  }
  categories.sort((a, b) => (b.growthPct ?? -Infinity) - (a.growthPct ?? -Infinity));

  const latestMonth = Number(latestDate.slice(5, 7));
  const remainingMonths: RemainingMonth[] = [];
  for (let m = 1; m <= 12; m++) {
    const key = `${year}-${pad(m)}`;
    const actual = sum(txns.filter((t) => t.date.slice(0, 7) === key).map((t) => t.amount));
    const projected = m > latestMonth ? dailyRunRate * monthEndDay(year, m) : null;
    remainingMonths.push({ month: key, actual: m <= latestMonth ? actual : null, projected });
  }

  return {
    year,
    asOfDate: latestDate,
    asOfDay,
    daysInYear: yearDays,
    ytd,
    projectedAnnual,
    spentPctOfProjection: projectedAnnual ? (ytd / projectedAnnual) * 100 : 0,
    priorYearAnnual,
    traffic,
    dailyRunRate,
    monthlyRunRate: dailyRunRate * 30.4375,
    pace,
    categories,
    remainingMonths,
  };
}

function scenarioCategories(txns: readonly Txn[], projection: ProjectionReport): ScenarioCategory[] {
  const actual = monthlyTotals(txns);
  const months = actual.map((m) => m.month);
  const byCat = groupTxnsByCategory(txns);
  const out: ScenarioCategory[] = [];
  for (const c of projection.byCategory) {
    const rows = byCat.get(c.category) ?? [];
    const monthTotalsByCat = months.map((m) => sum(rows.filter((t) => monthKey(t) === m).map((t) => t.amount)));
    const active = monthTotalsByCat.filter((v) => v > 0);
    const priorAnnual = sum(rows.filter((t) => Number(t.date.slice(0, 4)) === Number(txns[txns.length - 1]?.date.slice(0, 4)) - 1).map((t) => t.amount));
    out.push({
      category: c.category,
      color: c.color,
      baselineMonthly: c.projected,
      baselineAnnual: c.projected * 12,
      medianMonthly: active.length ? median(active) : 0,
      priorAnnual,
    });
  }
  return out.sort((a, b) => b.baselineAnnual - a.baselineAnnual);
}

export function applyScenario(categories: readonly ScenarioCategory[], rules: readonly ScenarioRule[]): ScenarioImpact {
  const impactCategories = categories.map((c) => {
    let annual = c.baselineAnnual;
    for (const rule of rules.filter((r) => r.category === c.category)) {
      if (rule.type === "multiplier") annual *= rule.value;
      if (rule.type === "cap-monthly") annual = Math.min(annual, Math.max(0, rule.value) * 12);
      if (rule.type === "zero-months") annual = c.baselineMonthly * Math.max(0, 12 - rule.value);
    }
    annual = Math.max(0, annual);
    return { category: c.category, color: c.color, baselineAnnual: c.baselineAnnual, scenarioAnnual: annual, savings: Math.max(0, c.baselineAnnual - annual) };
  });
  const baselineAnnual = sum(impactCategories.map((c) => c.baselineAnnual));
  const scenarioAnnual = sum(impactCategories.map((c) => c.scenarioAnnual));
  const savings = Math.max(0, baselineAnnual - scenarioAnnual);
  return {
    baselineAnnual,
    scenarioAnnual,
    savings,
    categories: impactCategories.sort((a, b) => b.savings - a.savings),
    compound: [1, 5, 10, 20].map((year) => ({ year, value: futureValueAnnualContribution(savings, year) })),
  };
}

function futureValueAnnualContribution(annualSavings: number, years: number): number {
  if (years <= 1) return annualSavings;
  return annualSavings * (((1 + COMPOUND_RATE) ** years - 1) / COMPOUND_RATE);
}

function scenarioReport(txns: readonly Txn[], projection: ProjectionReport): ScenarioReport {
  const categories = scenarioCategories(txns, projection);
  const baselineAnnual = sum(categories.map((c) => c.baselineAnnual));
  const priorAnnual = sum(categories.map((c) => c.priorAnnual));
  const discretionary = categories.filter((c) => isDefaultDiscretionary(c.category));
  const shopping = categories.find((c) => /shopping/i.test(c.category)) ?? discretionary[0];
  const priorMultiplier = baselineAnnual > 0 && priorAnnual > 0 ? Math.min(1, priorAnnual / baselineAnnual) : 1;
  const largeByCat = new Map<string, number>();
  const rangeYears = Math.max(1, (txns[txns.length - 1]?.dayIndex ?? 0) - (txns[0]?.dayIndex ?? 0) + 1) / 365;
  for (const t of txns.filter((t) => t.amount >= MOMENTUM_LARGE_FLOOR)) largeByCat.set(t.category, (largeByCat.get(t.category) ?? 0) + t.amount / rangeYears);
  const bankLargeRules = categories
    .filter((c) => (largeByCat.get(c.category) ?? 0) > 0)
    .map((c) => ({ category: c.category, type: "cap-monthly" as const, value: Math.max(0, c.baselineMonthly - (largeByCat.get(c.category) ?? 0) / 12) }));
  const presetRules: Omit<ScenarioPreset, "impact">[] = [
    {
      name: "Trim the top 3",
      description: "Cut the three largest discretionary categories by 50%.",
      rules: discretionary.slice(0, 3).map((c) => ({ category: c.category, type: "multiplier" as const, value: 0.5 })),
    },
    {
      name: "Cap the spikes",
      description: "Cap every category at its own median active month.",
      rules: categories.filter((c) => c.medianMonthly > 0).map((c) => ({ category: c.category, type: "cap-monthly" as const, value: c.medianMonthly })),
    },
    {
      name: "Match last year",
      description: "Scale this year's projected pace down to last year's level.",
      rules: priorMultiplier < 1 ? categories.map((c) => ({ category: c.category, type: "multiplier" as const, value: priorMultiplier })) : [],
    },
    {
      name: "Zero shopping challenge",
      description: shopping ? `${shopping.category} goes to zero for 3 months.` : "No shopping-like category found yet.",
      rules: shopping ? [{ category: shopping.category, type: "zero-months" as const, value: 3 }] : [],
    },
    {
      name: "Bank every large purchase",
      description: "Redirect the annualized value of transactions over 2k.",
      rules: bankLargeRules,
    },
  ];
  return {
    categories,
    baselineAnnual,
    priorAnnual,
    presets: presetRules.map((p) => ({ ...p, impact: applyScenario(categories, p.rules) })),
  };
}

function dashboardInsights(report: Omit<ExtendedMetricsReport, "insights">): MetricLinkInsight[] {
  const insights: MetricLinkInsight[] = [];
  const recentEvents = report.momentum.events.slice(0, 5);
  const highMomentum = recentEvents.filter((e) => e.ratio >= 1.15).length;
  const topMomentumCat = report.momentum.byCategory[0];
  if (recentEvents.length >= 3 && topMomentumCat) {
    insights.push({
      metric: "momentum",
      text: `${highMomentum} of your last ${recentEvents.length} large purchases triggered high spending momentum. ${topMomentumCat.category} has the highest category ratio at ${topMomentumCat.averageRatio.toFixed(1)}x.`,
    });
  }

  const anomalyMonths = report.zScore.monthlyRates;
  const currAnomaly = anomalyMonths[anomalyMonths.length - 1];
  const prevAnomaly = anomalyMonths[anomalyMonths.length - 2];
  if (currAnomaly && currAnomaly.flagged > 0) {
    const topCats = report.zScore.heatmapCategories.slice(0, 2).join(" and ");
    insights.push({
      metric: "anomalies",
      text: `You flagged ${currAnomaly.flagged} anomalies this month${prevAnomaly ? `, ${currAnomaly.flagged >= prevAnomaly.flagged ? "up" : "down"} from ${prevAnomaly.flagged} last month` : ""}. Most were in ${topCats || "your largest categories"}.`,
    });
  }

  const impulseMonthly = report.impulse.monthly;
  if (impulseMonthly.length >= 3) {
    const first = impulseMonthly[Math.max(0, impulseMonthly.length - 3)];
    const last = impulseMonthly[impulseMonthly.length - 1];
    const top = report.impulse.topCategories[0]?.category;
    insights.push({
      metric: "impulse",
      text: `Your impulse rate moved from ${first.rate.toFixed(0)}% to ${last.rate.toFixed(0)}% over the past 3 months${top ? `, mostly driven by ${top}` : ""}.`,
    });
  }

  const yearEnd = report.yearEnd;
  const runawayCat = yearEnd?.categories.find((c) => c.beatPrior && c.priorAnnual > 0);
  if (yearEnd && runawayCat) {
    const day = Math.min(yearEnd.daysInYear, Math.max(1, Math.round((runawayCat.priorAnnual / runawayCat.projectedAnnual) * yearEnd.daysInYear)));
    insights.push({ metric: "year-end", text: `At current pace, your ${runawayCat.category} spending will exceed last year's total by day ${day}.` });
  }

  const trim = report.scenarios.presets.find((p) => p.name === "Trim the top 3");
  if (trim && trim.impact.savings > 0) {
    insights.push({ metric: "scenarios", text: `If you applied "Trim the top 3" for a year, projected savings would be ${Math.round(trim.impact.savings).toLocaleString("en-US")}.` });
  }

  if (insights.length === 0 && report.projection.nextMonth) {
    insights.push({
      metric: "projection",
      text: `Next month is projecting ${report.projection.directionPct >= 0 ? "above" : "below"} your 3-month average by ${Math.abs(report.projection.directionPct).toFixed(0)}%.`,
    });
  }
  return insights.slice(0, 5);
}

export function extendedMetrics(records: ExpenseRecord[], options: ExtendedMetricsOptions = {}): ExtendedMetricsReport {
  const txns = trueSpendingTxns(records);
  const projectionMethod = options.projectionMethod ?? "weighted";
  const zScore = zScoreReport(txns);
  const rolling = rollingReport(txns);
  const impulse = impulseReport(records, txns, options);
  const momentum = momentumReport(txns);
  const projection = projectionReport(txns, projectionMethod);
  const yearEnd = yearEndReport(txns);
  const scenarios = scenarioReport(txns, projection);
  const base = { transactions: txns, zScore, rolling, impulse, momentum, projection, yearEnd, scenarios };
  return { ...base, insights: dashboardInsights(base) };
}
