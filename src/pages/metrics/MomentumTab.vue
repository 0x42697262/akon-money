<script setup lang="ts">
// Spending momentum: classification tile, per-event mini-bar timeline,
// ratio distribution + per-category charts, and the event detail card.
import { computed, ref, toRef } from "vue";
import { Bar } from "vue-chartjs";
import type { ChartData } from "chart.js";
import { barOptions, horizontalBarOptions } from "../../lib/chart-options";
import { fullDate, money, signedPct } from "../../lib/format";
import type { ExtendedMetricsReport } from "../../lib/extended-metrics";
import "../../lib/charts";

const props = defineProps<{ report: ExtendedMetricsReport }>();
const report = toRef(props, "report");

const momentumBinData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: report.value.momentum.ratioBins.map((b) => b.label),
  datasets: [{ label: "Events", data: report.value.momentum.ratioBins.map((b) => b.count), backgroundColor: "#5856D6", borderRadius: 4 }],
}));
const momentumCategoryData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: report.value.momentum.byCategory.slice(0, 8).map((c) => c.category),
  datasets: [{ label: "Momentum ratio", data: report.value.momentum.byCategory.slice(0, 8).map((c) => c.averageRatio), backgroundColor: "#FF9500", borderRadius: 4 }],
}));
const selectedMomentumId = ref<number | null>(null);
const selectedMomentumEvent = computed(() => report.value.momentum.events.find((e) => e.id === selectedMomentumId.value) ?? report.value.momentum.events[0] ?? null);
</script>

<template>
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

<style scoped>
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
.rank-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 0;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
  font-size: 13px;
}
.rank-line:first-of-type {
  border-top: none;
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
@media (max-width: 520px) {
  .event-strip {
    grid-template-columns: 1fr;
  }
}
</style>
