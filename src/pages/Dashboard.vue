<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
import { Line, Doughnut, Bar } from "vue-chartjs";
import type { ChartData, ChartOptions } from "chart.js";
import { useQuasar } from "quasar";
import { api, type DashboardMetrics } from "../lib/api";
import { renderPeso } from "../lib/money";
import "../lib/charts";

const $q = useQuasar();
const m = ref<DashboardMetrics | null>(null);
const loading = ref(true);

const tiles = computed(() => {
  const d = m.value;
  if (!d) return [];
  return [
    { label: "Today", value: renderPeso(d.total_today) },
    { label: "This Week", value: renderPeso(d.total_week) },
    { label: "This Month", value: renderPeso(d.total_month) },
    { label: "Proj. Month", value: renderPeso(d.projected_month) },
    { label: "Avg / Day", value: renderPeso(d.avg_daily) },
    { label: "Avg / Txn", value: renderPeso(d.avg_transaction) },
    { label: "Highest", value: renderPeso(d.highest_expense) },
    { label: "Burn / Day", value: renderPeso(d.burn_rate) },
    { label: "Proj. Week", value: renderPeso(d.projected_week) },
    { label: "Expenses", value: String(d.expense_count) },
  ];
});

const peso = (minor: number) => minor / 100;

const lineData = computed<ChartData<"line">>(() => ({
  labels: m.value?.daily_trend.map((d) => d.date.slice(5)) ?? [],
  datasets: [
    {
      label: "Daily spend",
      data: m.value?.daily_trend.map((d) => peso(d.total_minor)) ?? [],
      borderColor: "#2B6FF0",
      backgroundColor: "rgba(43,111,240,0.12)",
      fill: true,
      tension: 0.3,
      pointRadius: 2,
    },
  ],
}));

const donutData = computed<ChartData<"doughnut">>(() => {
  const t = m.value?.by_tag.slice(0, 8) ?? [];
  return {
    labels: t.map((x) => x.name),
    datasets: [{ data: t.map((x) => peso(x.total_minor)), backgroundColor: t.map((x) => x.color) }],
  };
});

const barData = computed<ChartData<"bar">>(() => {
  const t = m.value?.top_tags ?? [];
  return {
    labels: t.map((x) => x.name),
    datasets: [{ label: "Spend", data: t.map((x) => peso(x.total_minor)), backgroundColor: t.map((x) => x.color) }],
  };
});

const baseOptions: ChartOptions = {
  responsive: true,
  maintainAspectRatio: false,
  plugins: { legend: { display: false } },
};
const lineOptions: ChartOptions<"line"> = { ...baseOptions } as ChartOptions<"line">;
const donutOptions: ChartOptions<"doughnut"> = {
  responsive: true,
  maintainAspectRatio: false,
  plugins: { legend: { position: "right" } },
};
const barOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  indexAxis: "y",
  plugins: { legend: { display: false } },
};

const hasData = computed(() => (m.value?.expense_count ?? 0) > 0);

onMounted(async () => {
  try {
    m.value = await api.dashboard();
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  } finally {
    loading.value = false;
  }
});
</script>

<template>
  <q-page class="q-pa-md">
    <div class="text-h5 q-mb-md">Dashboard</div>

    <div v-if="!hasData && !loading" class="card q-pa-lg text-center text-grey-6">
      No spending yet. Add an expense to see your metrics.
    </div>

    <template v-else>
      <div class="row q-col-gutter-sm q-mb-sm">
        <div v-for="t in tiles" :key="t.label" class="col-6">
          <div class="card q-pa-md">
            <div class="metric-label">{{ t.label }}</div>
            <div class="metric-value">{{ t.value }}</div>
          </div>
        </div>
      </div>

      <div class="card q-pa-md q-mb-sm">
        <div class="metric-label q-mb-sm">Spending — last 30 days</div>
        <div class="chart-box"><Line :data="lineData" :options="lineOptions" /></div>
      </div>

      <div class="card q-pa-md q-mb-sm">
        <div class="metric-label q-mb-sm">By category</div>
        <div class="chart-box"><Doughnut :data="donutData" :options="donutOptions" /></div>
      </div>

      <div class="card q-pa-md q-mb-sm">
        <div class="metric-label q-mb-sm">Top tags</div>
        <div class="chart-box"><Bar :data="barData" :options="barOptions" /></div>
      </div>

      <div v-if="m" class="card q-pa-sm">
        <div class="metric-label q-pa-sm">Recent</div>
        <q-list separator>
          <q-item v-for="e in m.recent" :key="e.id">
            <q-item-section>
              <q-item-label>{{ e.description || "(no description)" }}</q-item-label>
              <q-item-label caption>{{ new Date(e.spent_at).toLocaleDateString() }}</q-item-label>
            </q-item-section>
            <q-item-section side>
              <span class="text-weight-bold">{{ e.amount_display }}</span>
            </q-item-section>
          </q-item>
        </q-list>
      </div>
    </template>
  </q-page>
</template>

<style scoped>
.chart-box {
  position: relative;
  height: 220px;
}
</style>
