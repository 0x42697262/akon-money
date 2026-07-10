<script setup lang="ts">
// Impulse spending: rate/total/trend tiles, threshold + category controls
// (persisted by the shell), monthly trend, category breakdown, day/time heat.
import { computed, toRef } from "vue";
import { Bar } from "vue-chartjs";
import type { ChartData } from "chart.js";
import { dualAxisBarOptions, heatStyle, horizontalBarOptions } from "../../lib/chart-options";
import { money, monthShort, pct } from "../../lib/format";
import type { ExtendedMetricsReport } from "../../lib/extended-metrics";
import ChipPicker from "../../components/ChipPicker.vue";
import "../../lib/charts";

const props = defineProps<{ report: ExtendedMetricsReport }>();
const report = toRef(props, "report");

const threshold = defineModel<number>("threshold", { required: true });
const categories = defineModel<string[]>("categories", { required: true });

const availableImpulseCategories = computed(() => report.value.impulse.availableCategories);
const impulseCategoryOptions = computed(() =>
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
  get: () => categories.value,
  set: (v) => {
    categories.value = Array.isArray(v) ? v : v ? [v] : [];
  },
});

const impulseTrendIcon = computed(() => {
  if (report.value.impulse.trend === "up") return "trending_up";
  if (report.value.impulse.trend === "down") return "trending_down";
  return "trending_flat";
});

const impulseMonthlyData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: report.value.impulse.monthly.map((m) => monthShort(m.month)),
  datasets: [
    { label: "Impulse total", data: report.value.impulse.monthly.map((m) => m.impulseTotal), backgroundColor: "rgba(43,111,240,0.35)", borderColor: "#2B6FF0", borderRadius: 4, yAxisID: "y" },
    { type: "line", label: "Impulse rate", data: report.value.impulse.monthly.map((m) => m.rate), borderColor: "#FF9500", backgroundColor: "#FF9500", pointRadius: 3, tension: 0.25, yAxisID: "y1" },
  ],
} as ChartData<"bar", number[], string>));
const impulseCategoryData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: report.value.impulse.topCategories.slice(0, 8).map((c) => c.category),
  datasets: [
    { label: "Count", data: report.value.impulse.topCategories.slice(0, 8).map((c) => c.count), backgroundColor: "#2B6FF0", borderRadius: 4 },
  ],
}));
const maxImpulseHeat = computed(() => Math.max(1, ...report.value.impulse.dayTime.map((c) => c.count)));
</script>

<template>
  <div class="card q-pa-md q-mb-sm">
    <div class="impulse-grid">
      <div>
        <div class="metric-label">Impulse rate</div>
        <div class="metric-value">{{ pct(report.impulse.rate, 0) }}</div>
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
    <q-slider v-model="threshold" :min="50" :max="2000" :step="50" label color="primary" />
    <ChipPicker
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
    <div class="chart-box"><Bar :data="impulseMonthlyData" :options="dualAxisBarOptions" /></div>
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

<style scoped>
.chart-box {
  position: relative;
  height: 240px;
}
.tile-sub {
  color: var(--ios-muted);
  font-size: 0.78rem;
}
.impulse-grid {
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
@media (max-width: 520px) {
  .impulse-grid {
    grid-template-columns: 1fr;
  }
}
</style>
