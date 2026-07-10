<script setup lang="ts">
// One month's full breakdown: a single stacked bar where tapping a segment
// (or legend row) switches the highlighted series, plus that series' stats
// and transactions. In Category mode series are super-categories; in Tags
// mode they're individual tags. Untagged spend is folded back in as
// "Uncategorized" so the bar equals the Dashboard bar the user tapped.
import { computed, ref, watch } from "vue";
import { Bar } from "vue-chartjs";
import type { ChartData, ChartOptions } from "chart.js";
import { UNCATEGORIZED, type AnalyticsReport, type CategoryTotal } from "../../lib/analytics";
import type { ExpenseRecord } from "../../lib/api";
import { hoverPointer } from "../../lib/chart-options";
import { amountOf, money, monthTitle, pct } from "../../lib/format";
import StatRow from "../../components/StatRow.vue";
import RankRow from "../../components/RankRow.vue";
import TxnListCard from "./TxnListCard.vue";
import "../../lib/charts";

const props = defineProps<{
  clipped: ExpenseRecord[];
  report: AnalyticsReport;
  dim: "tag" | "category";
  from: string;
  /** Initially highlighted series (from ?name=). */
  initial: string;
}>();

// Local so switching the highlight doesn't spam the browser history.
const monthSel = ref(props.initial);
watch(
  () => props.initial,
  (n) => (monthSel.value = n)
);

const monthSeries = computed<CategoryTotal[]>(() => {
  const base = props.dim === "category" ? props.report.superCategories : props.report.categories;
  const untagged = props.clipped.filter((e) => e.tags.length === 0);
  if (untagged.length === 0) return base;
  const total = untagged.reduce((s, e) => s + amountOf(e), 0);
  const row: CategoryTotal = {
    name: UNCATEGORIZED,
    total,
    count: untagged.length,
    pct_of_total: 0,
    avg_per_tx: total / untagged.length,
    color: "#8E8E93",
  };
  return [...base, row].sort((a, b) => b.total - a.total);
});
const monthGrand = computed(() => monthSeries.value.reduce((s, r) => s + r.total, 0));
const monthSelRow = computed(() => monthSeries.value.find((r) => r.name === monthSel.value) ?? null);

/** Real color for the highlighted series, a faded wash for the rest. */
function muted(hex: string): string {
  return /^#[0-9a-fA-F]{6}$/.test(hex) ? `${hex}3D` : "rgba(142,142,147,0.24)";
}
// One stacked bar: each series is a dataset with a single value so tapping a
// segment maps cleanly to datasetIndex → monthSeries[i].
const monthBarData = computed<ChartData<"bar">>(() => ({
  labels: [monthTitle(props.from.slice(0, 7))],
  datasets: monthSeries.value.map((r) => ({
    label: r.name,
    data: [r.total],
    backgroundColor: r.name === monthSel.value ? r.color : muted(r.color),
    borderColor: "#ffffff",
    borderWidth: 1,
  })),
}));
function selectSeries(datasetIndex: number): void {
  const name = monthSeries.value[datasetIndex]?.name;
  if (name) monthSel.value = name;
}
const monthBarOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { stacked: true, grid: { display: false } }, y: { stacked: true } },
  plugins: { legend: { display: false } },
  onClick(event, _elements, chart) {
    if (!event.native) return;
    const hit = chart.getElementsAtEventForMode(event.native, "nearest", { intersect: true }, false);
    if (hit.length > 0) selectSeries(hit[0].datasetIndex);
  },
  onHover: hoverPointer,
};

// Transactions for the highlighted series only.
const monthSelTxns = computed<ExpenseRecord[]>(() =>
  props.clipped
    .filter((e) =>
      monthSel.value === UNCATEGORIZED
        ? e.tags.length === 0
        : e.tags.some((t) => (props.dim === "category" ? t.category : t.name) === monthSel.value)
    )
    .sort((a, b) => b.spent_at.localeCompare(a.spent_at))
);

const selStats = computed(() => [
  { label: "Selected", value: monthSel.value },
  { label: "Total", value: money(monthSelRow.value?.total ?? 0) },
  {
    label: "Share",
    value: monthGrand.value ? pct(((monthSelRow.value?.total ?? 0) / monthGrand.value) * 100, 0) : "0%",
  },
  { label: "Txns", value: String(monthSelTxns.value.length) },
]);
</script>

<template>
  <div v-if="monthSeries.length === 0" class="card q-pa-lg text-center text-grey-6">
    No spending in this month.
  </div>
  <template v-else>
    <div class="card q-pa-md q-mb-sm">
      <div class="metric-label q-mb-sm">Month total {{ money(monthGrand) }}</div>
      <div class="chart-box"><Bar :data="monthBarData" :options="monthBarOptions" /></div>
      <div class="text-caption text-grey-6 q-mt-xs">Tap a segment to switch {{ dim === "category" ? "category" : "tag" }}</div>
      <div class="q-mt-sm">
        <RankRow
          v-for="r in monthSeries"
          :key="r.name"
          :color="r.color"
          :name="r.name"
          :mid="monthGrand ? pct((r.total / monthGrand) * 100, 0) : '0%'"
          :value="money(r.total)"
          :selected="r.name === monthSel"
          tappable
          @click="monthSel = r.name"
        />
      </div>
    </div>

    <StatRow :stats="selStats" />

    <TxnListCard
      :expenses="monthSelTxns"
      :empty-text="`No transactions for this ${dim === 'category' ? 'category' : 'tag'} this month.`"
      :focus="{ dim, name: monthSel }"
    />
  </template>
</template>

<style scoped>
.chart-box {
  position: relative;
  height: 200px;
}
</style>
