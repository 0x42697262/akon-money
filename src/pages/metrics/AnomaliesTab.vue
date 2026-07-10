<script setup lang="ts">
// Z-score anomalies: feed, rate-over-time line, category/month heatmap, and a
// per-anomaly histogram dialog.
import { computed, ref, toRef } from "vue";
import { Bar, Line } from "vue-chartjs";
import type { ChartData, ChartOptions } from "chart.js";
import { heatStyle, histogramOptions, LEGEND_BOTTOM } from "../../lib/chart-options";
import { fullDate, money, monthShort } from "../../lib/format";
import type { ExtendedMetricsReport, ZScoreAnomaly } from "../../lib/extended-metrics";
import "../../lib/charts";

const props = defineProps<{ report: ExtendedMetricsReport }>();
const report = toRef(props, "report");

const anomalyFeedExpanded = ref(false);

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
  plugins: { ...LEGEND_BOTTOM },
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

function heatCount(category: string, month: string): number {
  return report.value.zScore.heatmap.find((c) => c.category === category && c.month === month)?.count ?? 0;
}

const maxAnomalyHeat = computed(() => Math.max(1, ...report.value.zScore.heatmap.map((c) => c.count)));
</script>

<template>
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
.empty-line {
  color: var(--ios-muted);
  font-size: 0.78rem;
}
.tappable {
  cursor: pointer;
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
.heatmap {
  display: grid;
  grid-template-columns: minmax(76px, 1.1fr) repeat(var(--cols, 6), minmax(42px, 1fr));
  gap: 4px;
  overflow-x: auto;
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
.dialog-card {
  width: 100%;
  max-width: 520px;
}
</style>
