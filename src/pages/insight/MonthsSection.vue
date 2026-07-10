<script setup lang="ts">
// Monthly breakdown: month bar (tap to filter), selection-aware stats, and
// the matching transactions.
import { computed, ref } from "vue";
import { localDateKey, type AnalyticsReport } from "../../lib/analytics";
import type { ExpenseRecord } from "../../lib/api";
import { amountOf, money, monthShort } from "../../lib/format";
import StatRow from "../../components/StatRow.vue";
import FilterBar from "../../components/FilterBar.vue";
import TxnListCard from "./TxnListCard.vue";

const props = defineProps<{ clipped: ExpenseRecord[]; report: AnalyticsReport }>();

const monthPick = ref<string[]>([]);
const monthBuckets = computed(() =>
  props.report.monthly.map((b) => ({ key: b.key, label: monthShort(b.key), total: b.total }))
);
const monthFilteredTxns = computed<ExpenseRecord[]>(() => {
  const sel = new Set(monthPick.value);
  const base = sel.size
    ? props.clipped.filter((e) => sel.has(localDateKey(e.spent_at).slice(0, 7)))
    : props.clipped;
  return [...base].sort((a, b) => b.spent_at.localeCompare(a.spent_at));
});
const monthStats = computed(() => {
  const txns = monthFilteredTxns.value;
  const total = txns.reduce((s, e) => s + amountOf(e), 0);
  const months = new Set(txns.map((e) => localDateKey(e.spent_at).slice(0, 7))).size;
  return [
    { label: "Total", value: money(total) },
    { label: "Txns", value: String(txns.length) },
    { label: "Avg/txn", value: money(txns.length ? total / txns.length : 0) },
    { label: "Per month", value: money(months ? total / months : 0) },
  ];
});
</script>

<template>
  <div class="card q-pa-md q-mb-sm">
    <FilterBar v-model="monthPick" :buckets="monthBuckets" />
    <div class="text-caption text-grey-6 q-mt-xs">
      {{ monthPick.length ? `${monthPick.length} month(s) selected · tap to toggle` : "Tap bars to filter by month (multiple allowed)" }}
    </div>
  </div>
  <StatRow :stats="monthStats" />
  <TxnListCard :expenses="monthFilteredTxns" empty-text="No spending in this range." />
</template>
