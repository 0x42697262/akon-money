<script setup lang="ts">
// One tag's breakdown: summary stats, tappable monthly bar (selection scopes
// both the stats and the list), trend lines, and its transactions.
import { computed, ref } from "vue";
import { categorySeries, localDateKey, type AnalyticsReport } from "../../lib/analytics";
import type { ExpenseRecord } from "../../lib/api";
import { cv, linearSlope, mean, sum } from "../../lib/stats";
import { money, monthShort, pct } from "../../lib/format";
import StatRow from "../../components/StatRow.vue";
import FilterBar from "../../components/FilterBar.vue";
import TxnListCard from "./TxnListCard.vue";

const props = defineProps<{ clipped: ExpenseRecord[]; report: AnalyticsReport; name: string }>();

const catSeries = computed(() => categorySeries(props.clipped, props.name));
const catTxns = computed(() =>
  props.clipped
    .filter((e) => e.tags.some((t) => t.name === props.name))
    .sort((a, b) => b.spent_at.localeCompare(a.spent_at))
);
const catColor = computed(
  () => catTxns.value[0]?.tags.find((t) => t.name === props.name)?.color ?? "#2B6FF0"
);
// Monthly bar for this tag; tap bars to filter the list to those months.
const catMonthPick = ref<string[]>([]);
const catBuckets = computed(() =>
  catSeries.value.months.map((m, i) => ({
    key: m,
    label: monthShort(m),
    total: catSeries.value.values[i],
    color: catColor.value,
  }))
);
const catFilteredTxns = computed<ExpenseRecord[]>(() => {
  const sel = new Set(catMonthPick.value);
  return sel.size
    ? catTxns.value.filter((e) => sel.has(localDateKey(e.spent_at).slice(0, 7)))
    : catTxns.value;
});

// The monthly series restricted to the tapped bars (all months when none are
// picked). Every summary below is derived from this so the stats track the bar
// selection exactly like the transaction list does.
const catViewMonths = computed<{ months: string[]; values: number[] }>(() => {
  const sel = new Set(catMonthPick.value);
  if (sel.size === 0) return { months: catSeries.value.months, values: catSeries.value.values };
  const months: string[] = [];
  const values: number[] = [];
  catSeries.value.months.forEach((m, i) => {
    if (sel.has(m)) {
      months.push(m);
      values.push(catSeries.value.values[i]);
    }
  });
  return { months, values };
});
const catSummary = computed(() => {
  const { months, values } = catViewMonths.value;
  const active = values.filter((v) => v > 0);
  const mid = Math.floor(values.length / 2);
  const firstHalf = mean(values.slice(0, mid));
  const secondHalf = mean(values.slice(mid));
  return {
    total: sum(values),
    txnCount: catFilteredTxns.value.length,
    presence_pct: months.length ? (active.length / months.length) * 100 : 0,
    cv_all_months: cv(values),
    monthly_avg_active: mean(active),
    first_half_avg: firstHalf,
    second_half_avg: secondHalf,
    growth_pct: firstHalf === 0 ? null : ((secondHalf - firstHalf) / firstHalf) * 100,
    slope_per_month: linearSlope(values),
    monthCount: months.length,
  };
});
const catStats = computed(() => [
  { label: "Total", value: money(catSummary.value.total) },
  { label: "Txns", value: String(catSummary.value.txnCount) },
  { label: "Presence", value: pct(catSummary.value.presence_pct, 0) },
  { label: "Volatility", value: `CV ${catSummary.value.cv_all_months.toFixed(2)}` },
]);
</script>

<template>
  <StatRow :stats="catStats" />

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Monthly spend</div>
    <FilterBar v-model="catMonthPick" :buckets="catBuckets" :accent="catColor" />
    <div class="text-caption text-grey-6 q-mt-xs">
      {{ catMonthPick.length ? `${catMonthPick.length} month(s) selected · tap to toggle` : "Tap bars to filter by month (multiple allowed)" }}
    </div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="rank-line">
      <span>Avg per active month</span>
      <span class="rank-strong">{{ money(catSummary.monthly_avg_active) }}</span>
    </div>
    <div v-if="catSummary.monthCount >= 2" class="rank-line">
      <span>First-half vs second-half</span>
      <span class="rank-strong">
        {{ money(catSummary.first_half_avg) }} → {{ money(catSummary.second_half_avg) }}
      </span>
    </div>
    <div v-if="catSummary.monthCount >= 2" class="rank-line">
      <span>Growth</span>
      <span class="rank-strong">
        {{ catSummary.growth_pct === null ? "New" : `${catSummary.growth_pct >= 0 ? "+" : ""}${catSummary.growth_pct.toFixed(1)}%` }}
      </span>
    </div>
    <div v-if="catSummary.monthCount >= 2" class="rank-line">
      <span>Trend per month</span>
      <span class="rank-strong">{{ money(catSummary.slope_per_month) }}/mo</span>
    </div>
  </div>

  <TxnListCard
    :expenses="catFilteredTxns"
    empty-text="No transactions with this tag in the range."
    label="Transactions"
    :focus="{ dim: 'tag', name }"
  />
</template>

<style scoped>
.rank-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 5px 0;
  font-size: 13px;
  border-top: 1px solid rgba(0, 0, 0, 0.05);
}
.rank-line:first-of-type {
  border-top: none;
}
.rank-strong {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
</style>
