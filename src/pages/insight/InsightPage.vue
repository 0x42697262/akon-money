<script setup lang="ts">
// Drill-down breakdowns behind the Dashboard cards. One shell, one section
// component per kind:
//   /insight/tier?label=Large      transactions inside one spending tier
//   /insight/days                  spending days ranked, expandable to txns
//   /insight/transactions          biggest individual transactions
//   /insight/category?name=Rent    one tag: monthly chart + stats + txns
//   /insight/super?name=Food       a super-category: member tags + txns
//   /insight/dow | /insight/months bar + tap-to-filter breakdowns
//   /insight/month?dim=tag&name=X  one month's full breakdown, tap to switch
//   /insight/other                 everything behind the donut's "Other"
// All kinds inherit the Dashboard's date range via ?from/&to.
import { computed, onMounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useQuasar } from "quasar";
import { storeToRefs } from "pinia";
import { analyze, filterByDateRange } from "../../lib/analytics";
import { longDate, monthTitle } from "../../lib/format";
import { notify } from "../../lib/notify";
import { errorMessage } from "../../lib/errors";
import { useExpensesStore } from "../../stores/expenses";
import TierSection from "./TierSection.vue";
import DaysSection from "./DaysSection.vue";
import TransactionsSection from "./TransactionsSection.vue";
import CategorySection from "./CategorySection.vue";
import SuperSection from "./SuperSection.vue";
import DowSection from "./DowSection.vue";
import MonthsSection from "./MonthsSection.vue";
import MonthSection from "./MonthSection.vue";
import OtherSection from "./OtherSection.vue";

const route = useRoute();
const router = useRouter();
const $q = useQuasar();
const expensesStore = useExpensesStore();
const { records } = storeToRefs(expensesStore);
const { ensureLoaded } = expensesStore;

onMounted(() => {
  void ensureLoaded().catch((e) => {
    if (records.value.length === 0)
      notify($q, { type: "negative", message: errorMessage(e) });
  });
});

function goBack(): void {
  if (window.history.length > 1) router.back();
  else router.push("/dashboard");
}

const kind = computed(() => String(route.params.kind ?? ""));
const from = computed(() => String(route.query.from ?? ""));
const to = computed(() => String(route.query.to ?? ""));
const tierLabel = computed(() => String(route.query.label ?? ""));
const categoryName = computed(() => String(route.query.name ?? ""));
// `month`/`other` kinds: whether series are super-categories or tags.
const dim = computed(() => (String(route.query.dim ?? "tag") === "category" ? "category" : "tag"));

function toInsight(k: string, extra: Record<string, string> = {}): void {
  router.push({ path: `/insight/${k}`, query: { from: from.value, to: to.value, ...extra } });
}

// One clip + one engine pass, shared by whichever section renders.
const clipped = computed(() => filterByDateRange(records.value, from.value, to.value));
const report = computed(() => analyze(clipped.value));

const rangeSub = computed(() => {
  const pts = report.value.dailyPoints;
  if (pts.length === 0) return "No data in this range";
  return `${longDate(pts[0].date)} – ${longDate(pts[pts.length - 1].date)}`;
});

const title = computed(() => {
  switch (kind.value) {
    case "tier":
      return `${tierLabel.value} transactions`;
    case "days":
      return "Top spending days";
    case "transactions":
      return "Biggest transactions";
    case "category":
      return categoryName.value;
    case "super":
      return categoryName.value;
    case "dow":
      return "Spending by day of week";
    case "months":
      return "Monthly spending";
    case "month":
      return monthTitle(from.value.slice(0, 7));
    case "other":
      return dim.value === "category" ? "All categories" : "All tags";
    default:
      return "Breakdown";
  }
});
</script>

<template>
  <q-page class="q-pa-md">
    <div class="row items-center q-mb-xs">
      <q-btn flat round dense icon="arrow_back" aria-label="Back" class="q-mr-sm" @click="goBack" />
      <div class="text-h5 title-text">{{ title }}</div>
    </div>
    <div class="text-caption text-grey-6 q-mb-md q-ml-xs">{{ rangeSub }}</div>

    <TierSection v-if="kind === 'tier'" :clipped="clipped" :report="report" :label="tierLabel" />
    <DaysSection v-else-if="kind === 'days'" :clipped="clipped" :report="report" />
    <TransactionsSection v-else-if="kind === 'transactions'" :clipped="clipped" />
    <CategorySection
      v-else-if="kind === 'category'"
      :clipped="clipped"
      :report="report"
      :name="categoryName"
    />
    <SuperSection
      v-else-if="kind === 'super'"
      :clipped="clipped"
      :report="report"
      :name="categoryName"
      @drill="toInsight"
    />
    <DowSection v-else-if="kind === 'dow'" :clipped="clipped" :report="report" />
    <MonthsSection v-else-if="kind === 'months'" :clipped="clipped" :report="report" />
    <MonthSection
      v-else-if="kind === 'month'"
      :clipped="clipped"
      :report="report"
      :dim="dim"
      :from="from"
      :initial="categoryName"
    />
    <OtherSection v-else-if="kind === 'other'" :report="report" :dim="dim" @drill="toInsight" />
    <div v-else class="card q-pa-lg text-center text-grey-6">Unknown breakdown.</div>
  </q-page>
</template>

<style scoped>
.title-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
