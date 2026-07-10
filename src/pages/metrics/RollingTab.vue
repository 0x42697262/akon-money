<script setup lang="ts">
// Rolling-baseline anomalies: contextual feed (recent vs historical), the
// rolling-median line per category, and the reactivation timeline.
import { computed, ref, toRef, watch } from "vue";
import { Line } from "vue-chartjs";
import type { ChartData, ChartOptions } from "chart.js";
import { LEGEND_BOTTOM } from "../../lib/chart-options";
import { fullDate, money } from "../../lib/format";
import type { ExtendedMetricsReport } from "../../lib/extended-metrics";
import ChipPicker from "../../components/ChipPicker.vue";
import "../../lib/charts";

interface CategoryChipOption {
  label: string;
  value: string;
  color?: string;
  count?: number;
}

const props = defineProps<{ report: ExtendedMetricsReport }>();
const report = toRef(props, "report");

const rollingFeedExpanded = ref(false);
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
  plugins: { ...LEGEND_BOTTOM },
};

function laneLeft(day: number): string {
  const range = Math.max(1, report.value.rolling.maxDay - report.value.rolling.minDay);
  return `${((day - report.value.rolling.minDay) / range) * 100}%`;
}

function laneWidth(start: number, end: number): string {
  const range = Math.max(1, report.value.rolling.maxDay - report.value.rolling.minDay);
  return `${Math.max(1, ((end - start + 1) / range) * 100)}%`;
}
</script>

<template>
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
    <ChipPicker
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
.empty-line {
  color: var(--ios-muted);
  font-size: 0.78rem;
}
.feed-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
  font-size: 13px;
}
.feed-row:first-of-type {
  border-top: none;
}
.feed-actions {
  display: flex;
  justify-content: center;
  padding-top: 6px;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
}
.feed-main {
  min-width: 0;
  flex: 1;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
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
</style>
