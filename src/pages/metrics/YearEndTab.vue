<script setup lang="ts">
// End-of-year projection: traffic-light forecast card, budget overlay,
// YTD pace line, category projections, and month-by-month remaining.
import { computed, ref, toRef } from "vue";
import { Bar, Line } from "vue-chartjs";
import type { ChartData } from "chart.js";
import { dualAxisBarOptions, horizontalBarOptions, projectionLineOptions } from "../../lib/chart-options";
import { money, monthShort, pct } from "../../lib/format";
import type { ExtendedMetricsReport } from "../../lib/extended-metrics";
import "../../lib/charts";

const props = defineProps<{ report: ExtendedMetricsReport }>();
const report = toRef(props, "report");
const yearEnd = computed(() => report.value.yearEnd);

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
</script>

<template>
  <div v-if="yearEnd" class="card q-pa-md q-mb-sm">
    <div class="year-card" :class="yearEnd.traffic">
      <div>
        <div class="metric-label">Year-end forecast</div>
        <div class="metric-value">{{ money(yearEnd.projectedAnnual) }}</div>
        <div class="tile-sub">At current pace, you'll end {{ yearEnd.year }} here. {{ pct(yearEnd.spentPctOfProjection, 0) }} of projected annual has been spent (day {{ yearEnd.asOfDay }} of {{ yearEnd.daysInYear }}).</div>
      </div>
      <q-badge :color="yearEnd.traffic === 'green' ? 'positive' : yearEnd.traffic === 'amber' ? 'orange' : 'negative'" :label="yearEnd.traffic" />
    </div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Budget overlay</div>
    <q-input v-model="budgetTarget" type="number" inputmode="decimal" dense outlined label="Annual spending target" prefix="₱" />
    <div v-if="budgetPlan" class="tile-sub q-mt-sm">
      Required monthly cap: <strong>{{ money(budgetPlan.monthlyCap) }}</strong>.
      <template v-if="budgetPlan.over">You'd need to cut spending {{ pct(budgetPlan.reductionPct, 0) }} for the rest of the year.</template>
    </div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">YTD pace line</div>
    <div class="chart-box"><Line :data="paceData" :options="projectionLineOptions" /></div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Year-end category projections</div>
    <div class="chart-box"><Bar :data="yearCategoryData" :options="horizontalBarOptions" /></div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Month-by-month remaining</div>
    <div class="chart-box"><Bar :data="remainingData" :options="dualAxisBarOptions" /></div>
  </div>
</template>

<style scoped>
.chart-box {
  position: relative;
  height: 240px;
}
.tile-sub {
  color: var(--ios-muted);
  font-size: 0.78rem;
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
</style>
