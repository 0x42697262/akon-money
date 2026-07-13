<script setup lang="ts">
// Extended-metrics shell: tab strip, ONE extendedMetrics() pass shared by all
// tabs, and the persisted analysis options. Each tab is its own component;
// App.vue keys the router-view so this shell stays mounted across kinds.
import { computed, onMounted, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useQuasar } from "quasar";
import { storeToRefs } from "pinia";
import { useLocalStorageRef, type StorageCodec } from "../../composables/useLocalStorageRef";
import { extendedMetrics, type ProjectionMethod } from "../../lib/extended-metrics";
import { filterByDateRange } from "../../lib/analytics";
import { fullDate } from "../../lib/format";
import { notify } from "../../lib/notify";
import { errorMessage } from "../../lib/errors";
import { useExpensesStore } from "../../stores/expenses";
import type { MetricKind, SavedScenario, StoredProjection } from "./types";
import AnomaliesTab from "./AnomaliesTab.vue";
import RollingTab from "./RollingTab.vue";
import ImpulseTab from "./ImpulseTab.vue";
import MomentumTab from "./MomentumTab.vue";
import ProjectionTab from "./ProjectionTab.vue";
import YearEndTab from "./YearEndTab.vue";
import ScenariosTab from "./ScenariosTab.vue";
import CompareTab from "./CompareTab.vue";

const route = useRoute();
const router = useRouter();
const $q = useQuasar();
const expensesStore = useExpensesStore();
const { records } = storeToRefs(expensesStore);
const { ensureLoaded } = expensesStore;

const METRICS: { kind: MetricKind; label: string; icon: string }[] = [
  { kind: "anomalies", label: "Z-score", icon: "warning" },
  { kind: "rolling", label: "Recent", icon: "timeline" },
  { kind: "impulse", label: "Impulse", icon: "bolt" },
  { kind: "momentum", label: "Momentum", icon: "trending_up" },
  { kind: "projection", label: "Next month", icon: "query_stats" },
  { kind: "year-end", label: "Year end", icon: "flag" },
  { kind: "scenarios", label: "What-if", icon: "science" },
  { kind: "compare", label: "Compare", icon: "compare_arrows" },
];

const metricTitle: Record<MetricKind, string> = {
  anomalies: "Z-score anomalies",
  rolling: "Rolling baseline anomalies",
  impulse: "Impulse score",
  momentum: "Spending momentum",
  projection: "Next-month projection",
  "year-end": "End-of-year projection",
  scenarios: "What-if scenarios",
  compare: "Compare tags",
};

onMounted(() => {
  void ensureLoaded().catch((e) => {
    if (records.value.length === 0) notify($q, { type: "negative", message: errorMessage(e) });
  });
});

function goBack(): void {
  if (window.history.length > 1) router.back();
  else router.push("/dashboard");
}

const kind = computed<MetricKind>(() => {
  const raw = String(route.params.kind ?? "anomalies") as MetricKind;
  return METRICS.some((m) => m.kind === raw) ? raw : "anomalies";
});
const from = computed(() => String(route.query.from ?? ""));
const to = computed(() => String(route.query.to ?? ""));

function navigateMetric(next: MetricKind): void {
  router.replace({ path: `/metrics/${next}`, query: { from: from.value, to: to.value } });
}

// Persisted analysis options. Keys and on-disk formats are historical — the
// method key stores the raw string (not JSON), everything else JSON.
const methodCodec: StorageCodec<ProjectionMethod> = {
  read: (raw) =>
    raw === "trailing" || raw === "linear" || raw === "weighted" ? raw : undefined,
  write: (v) => v,
};
const impulseThreshold = useLocalStorageRef<number>(
  "akon-money:metrics:impulse-threshold:v1",
  100,
  { validate: (v) => typeof v === "number" && v > 0 }
);
const impulseCategories = useLocalStorageRef<string[]>(
  "akon-money:metrics:impulse-cats:v1",
  [],
  { validate: (v) => Array.isArray(v) && v.every((x) => typeof x === "string") }
);
const projectionMethod = useLocalStorageRef<ProjectionMethod>(
  "akon-money:metrics:projection-method:v1",
  "weighted",
  { codec: methodCodec }
);
const savedProjections = useLocalStorageRef<StoredProjection[]>(
  "akon-money:metrics:projection-store:v1",
  [],
  { validate: (v) => Array.isArray(v) }
);
const savedScenarios = useLocalStorageRef<SavedScenario[]>(
  "akon-money:metrics:saved-scenarios:v1",
  [],
  { validate: (v) => Array.isArray(v) }
);
const compareTagIds = useLocalStorageRef<number[]>(
  "akon-money:metrics:compare-tags:v1",
  [],
  { validate: (v) => Array.isArray(v) && v.every((x) => typeof x === "number") }
);

// One engine pass shared by every tab.
const report = computed(() =>
  extendedMetrics(records.value, {
    from: from.value,
    to: to.value,
    impulseThreshold: impulseThreshold.value,
    impulseCategories: impulseCategories.value,
    projectionMethod: projectionMethod.value,
  })
);
// Range-clipped records (all of them) for the Compare tab, which counts tag
// exposure rather than true-spending transactions.
const clipped = computed(() => filterByDateRange(records.value, from.value, to.value));
const hasData = computed(() => report.value.transactions.length > 0);
const rangeSub = computed(() => {
  const txns = report.value.transactions;
  if (txns.length === 0) return "No true-spending transactions in this range";
  return `${fullDate(txns[0].date)} - ${fullDate(txns[txns.length - 1].date)} · transfer-only expenses excluded`;
});

// First run: seed the impulse category selection with the engine's defaults.
// Lives here (not in ImpulseTab) so it applies whichever tab is open.
watch(
  () => report.value.impulse.availableCategories,
  (cats) => {
    if (impulseCategories.value.length === 0)
      impulseCategories.value = cats.filter((c) => c.defaultIncluded).map((c) => c.category);
  },
  { immediate: true }
);
</script>

<template>
  <q-page class="q-pa-md">
    <div class="row items-center q-mb-xs">
      <q-btn flat round dense icon="arrow_back" aria-label="Back" class="q-mr-sm" @click="goBack" />
      <div class="text-h5 title-text">{{ metricTitle[kind] }}</div>
    </div>
    <div class="text-caption text-grey-6 q-mb-sm q-ml-xs">{{ rangeSub }}</div>

    <div class="metric-nav q-mb-sm">
      <button
        v-for="m in METRICS"
        :key="m.kind"
        type="button"
        class="metric-tab"
        :class="{ active: kind === m.kind }"
        @click="navigateMetric(m.kind)"
      >
        <q-icon :name="m.icon" size="16px" />
        <span>{{ m.label }}</span>
      </button>
    </div>

    <div v-if="!hasData" class="card q-pa-lg text-center text-grey-6">
      No true-spending transactions in this range. Widen the range or add non-transfer expenses.
    </div>

    <template v-else>
      <AnomaliesTab v-if="kind === 'anomalies'" :report="report" />
      <RollingTab v-else-if="kind === 'rolling'" :report="report" />
      <ImpulseTab
        v-else-if="kind === 'impulse'"
        :report="report"
        v-model:threshold="impulseThreshold"
        v-model:categories="impulseCategories"
      />
      <MomentumTab v-else-if="kind === 'momentum'" :report="report" />
      <ProjectionTab
        v-else-if="kind === 'projection'"
        :report="report"
        v-model:method="projectionMethod"
        v-model:saved="savedProjections"
      />
      <YearEndTab v-else-if="kind === 'year-end'" :report="report" />
      <ScenariosTab v-else-if="kind === 'scenarios'" :report="report" v-model:saved="savedScenarios" />
      <CompareTab v-else-if="kind === 'compare'" :clipped="clipped" v-model:tags="compareTagIds" />
    </template>
  </q-page>
</template>

<style scoped>
.title-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.metric-nav {
  display: flex;
  gap: 6px;
  overflow-x: auto;
  padding-bottom: 3px;
}
.metric-tab {
  border: 0;
  border-radius: 999px;
  padding: 7px 10px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  background: #fff;
  color: #6b6b70;
  font-size: 12px;
  white-space: nowrap;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.06);
}
.metric-tab.active {
  background: #2b6ff0;
  color: #fff;
}
</style>
