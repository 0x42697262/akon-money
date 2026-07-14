<script setup lang="ts">
// Next-month projection: method toggle (persisted by the shell), fan chart,
// per-category projections, and the record-and-compare accuracy tracker.
import { computed, toRef } from "vue";
import { Bar, Line } from "vue-chartjs";
import type { ChartData } from "chart.js";
import { barOptions, projectionLineOptions } from "../../lib/chart-options";
import { isoDay, money, monthShort, signedPct } from "../../lib/format";
import { debugLog } from "../../lib/debug-log";
import type { ExtendedMetricsReport, ProjectionMethod } from "../../lib/extended-metrics";
import type { StoredProjection } from "./types";
import "../../lib/charts";

const props = defineProps<{ report: ExtendedMetricsReport }>();
const report = toRef(props, "report");

const method = defineModel<ProjectionMethod>("method", { required: true });
const saved = defineModel<StoredProjection[]>("saved", { required: true });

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

const actualByMonth = computed(() => new Map(report.value.projection.actual.map((m) => [m.month, m.total])));
const projectionAccuracyRows = computed(() =>
  saved.value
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
  const replaced = saved.value.some((p) => p.targetMonth === next.month && p.method === method.value);
  const rest = saved.value.filter((p) => !(p.targetMonth === next.month && p.method === method.value));
  saved.value = [...rest, { targetMonth: next.month, method: method.value, central: next.central, low: next.low, high: next.high, savedAt: isoDay(new Date()) }];
  debugLog("INFO", "metrics", "projection_recorded", {
    target_month: next.month,
    method: method.value,
    replaced,
    saved_count: saved.value.length,
  });
}
</script>

<template>
  <div class="card q-pa-md q-mb-sm">
    <div class="section-head">
      <div>
        <div class="metric-label">Projection card</div>
        <div v-if="report.projection.nextMonth" class="metric-value">{{ money(report.projection.nextMonth.low) }} - {{ money(report.projection.nextMonth.high) }}</div>
        <div v-if="report.projection.nextMonth" class="tile-sub">Central estimate {{ money(report.projection.nextMonth.central) }} · {{ signedPct(report.projection.directionPct) }} vs 3-month average</div>
      </div>
      <q-btn-toggle v-model="method" dense unelevated toggle-color="primary" color="grey-3" text-color="grey-8" :options="projectionMethodOptions" />
    </div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Fan chart</div>
    <div class="chart-box"><Line :data="projectionFanData" :options="projectionLineOptions" /></div>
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

<style scoped>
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
.tile-sub,
.empty-line {
  color: var(--ios-muted);
  font-size: 0.78rem;
}
.proj-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
  font-size: 13px;
}
.proj-row:first-of-type {
  border-top: none;
}
.proj-row.peak {
  background: rgba(255, 59, 48, 0.06);
  border-radius: 8px;
  padding-left: 6px;
  padding-right: 6px;
}
.rank-name {
  min-width: 0;
  flex: 1;
  display: flex;
  align-items: center;
  gap: 6px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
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
</style>
