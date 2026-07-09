<script setup lang="ts">
import { computed, onMounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useQuasar } from "quasar";
import { filterByDateRange } from "../lib/analytics";
import { debugLog } from "../lib/debug-log";
import { extendedMetrics, type MetricLinkInsight } from "../lib/extended-metrics";
import { records, loading, ensureLoaded } from "../lib/expenses-store";
import { notify } from "../lib/notify";

const route = useRoute();
const router = useRouter();
const $q = useQuasar();

onMounted(() => {
  void ensureLoaded().catch((e) => {
    if (records.value.length === 0) notify($q, { type: "negative", message: String(e) });
  });
});

const from = computed(() => String(route.query.from ?? ""));
const to = computed(() => String(route.query.to ?? ""));
const clipped = computed(() => filterByDateRange(records.value, from.value, to.value));
const report = computed(() => extendedMetrics(clipped.value));
const insights = computed(() => report.value.insights);
const hasData = computed(() => report.value.transactions.length > 0);
const lastInsightLogSignature = ref("");

function goBack(): void {
  if (window.history.length > 1) router.back();
  else router.push("/dashboard");
}

function openMetric(kind: MetricLinkInsight["metric"]): void {
  debugLog("INFO", "insights", `smart insight opened metric=${kind} range=${from.value || "all"}..${to.value || "all"}`);
  router.push({ path: `/metrics/${kind}`, query: { from: from.value, to: to.value } });
}

function asLocal(iso: string): Date {
  const [y, m, d] = iso.split("-").map(Number);
  return new Date(y, m - 1, d);
}

function fullDate(iso: string): string {
  return asLocal(iso).toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
}

const rangeSub = computed(() => {
  const txns = report.value.transactions;
  if (txns.length === 0) return "No true-spending transactions in this range";
  return `${fullDate(txns[0].date)} - ${fullDate(txns[txns.length - 1].date)} · transfer-only expenses excluded`;
});

const iconForMetric: Record<MetricLinkInsight["metric"], string> = {
  anomalies: "warning",
  rolling: "timeline",
  impulse: "bolt",
  momentum: "trending_up",
  projection: "query_stats",
  "year-end": "flag",
  scenarios: "science",
};

const insightLogSignature = computed(() => {
  const txns = report.value.transactions;
  const first = txns[0]?.id ?? 0;
  const last = txns[txns.length - 1]?.id ?? 0;
  const metrics = insights.value.map((i) => i.metric).join(",");
  return `${from.value}|${to.value}|${txns.length}|${first}|${last}|${metrics}`;
});

watch(
  () => [insightLogSignature.value, loading.value] as const,
  ([signature]) => {
    if (loading.value && records.value.length === 0) return;
    if (signature === lastInsightLogSignature.value) return;
    lastInsightLogSignature.value = signature;

    const txns = report.value.transactions;
    const range = `${from.value || "all"}..${to.value || "all"}`;
    if (txns.length === 0) {
      debugLog("INFO", "insights", `smart insights empty range=${range} txns=0`);
      return;
    }
    if (insights.value.length === 0) {
      debugLog("INFO", "insights", `smart insights no strong findings range=${range} txns=${txns.length}`);
      return;
    }
    const metrics = [...new Set(insights.value.map((i) => i.metric))].join(",");
    debugLog("INFO", "insights", `smart insights generated range=${range} txns=${txns.length} insights=${insights.value.length} metrics=${metrics}`);
  },
  { immediate: true }
);
</script>

<template>
  <q-page class="q-pa-md">
    <div class="row items-center q-mb-xs">
      <q-btn flat round dense icon="arrow_back" aria-label="Back" class="q-mr-sm" @click="goBack" />
      <div class="text-h5 title-text">Smart insights</div>
    </div>
    <div class="text-caption text-grey-6 q-mb-md q-ml-xs">{{ rangeSub }}</div>

    <div v-if="!hasData" class="card q-pa-lg text-center text-grey-6">
      No true-spending transactions in this range. Widen the date range to generate smart insights.
    </div>

    <template v-else>
      <div v-if="insights.length" class="card q-pa-md q-mb-sm">
        <div class="metric-label q-mb-sm">Dashboard punch lines</div>
        <div
          v-for="i in insights"
          :key="i.text"
          class="insight-row tappable"
          role="button"
          @click="openMetric(i.metric)"
        >
          <div class="insight-icon"><q-icon :name="iconForMetric[i.metric]" size="20px" /></div>
          <div class="insight-copy">{{ i.text }}</div>
          <q-icon name="chevron_right" size="18px" class="row-chevron" />
        </div>
      </div>

      <div v-else class="card q-pa-lg text-center text-grey-6">
        No strong cross-metric insight yet. More months of true-spending history will make this smarter.
      </div>
    </template>
  </q-page>
</template>

<style scoped>
.title-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tappable {
  cursor: pointer;
}
.insight-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 0;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
}
.insight-row:first-of-type {
  border-top: none;
}
.insight-icon {
  width: 34px;
  height: 34px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #2b6ff0;
  background: rgba(43, 111, 240, 0.1);
  flex: none;
}
.insight-copy {
  flex: 1;
  min-width: 0;
  font-size: 14px;
  line-height: 1.35;
  color: #1c1c1e;
}
.row-chevron {
  color: var(--ios-muted);
  flex: none;
  margin-top: 8px;
}
</style>
