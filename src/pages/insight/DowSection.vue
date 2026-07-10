<script setup lang="ts">
// Day-of-week breakdown: weekday bar (tap to filter), selection-aware stats,
// and the matching transactions.
import { computed, ref } from "vue";
import { localDateKey, type AnalyticsReport } from "../../lib/analytics";
import type { ExpenseRecord } from "../../lib/api";
import { weekdayOf } from "../../lib/stats";
import { amountOf, money } from "../../lib/format";
import StatRow from "../../components/StatRow.vue";
import FilterBar from "../../components/FilterBar.vue";
import TxnListCard from "./TxnListCard.vue";

const props = defineProps<{ clipped: ExpenseRecord[]; report: AnalyticsReport }>();

const dowPick = ref<string[]>([]);
const dowBuckets = computed(() =>
  props.report.dayOfWeek.map((b) => ({ key: b.key, label: b.key.slice(0, 3), total: b.total }))
);
const dowFilteredTxns = computed<ExpenseRecord[]>(() => {
  const sel = new Set(dowPick.value);
  const base = sel.size
    ? props.clipped.filter((e) => sel.has(weekdayOf(localDateKey(e.spent_at))))
    : props.clipped;
  return [...base].sort((a, b) => b.spent_at.localeCompare(a.spent_at));
});
const dowStats = computed(() => {
  const txns = dowFilteredTxns.value;
  const total = txns.reduce((s, e) => s + amountOf(e), 0);
  const days = new Set(txns.map((e) => localDateKey(e.spent_at))).size;
  return [
    { label: "Total", value: money(total) },
    { label: "Txns", value: String(txns.length) },
    { label: "Avg/txn", value: money(txns.length ? total / txns.length : 0) },
    { label: "Per day", value: money(days ? total / days : 0) },
  ];
});
</script>

<template>
  <div class="card q-pa-md q-mb-sm">
    <FilterBar v-model="dowPick" :buckets="dowBuckets" />
    <div class="text-caption text-grey-6 q-mt-xs">
      {{ dowPick.length ? `${dowPick.length} weekday(s) selected · tap to toggle` : "Tap bars to filter by weekday (multiple allowed)" }}
    </div>
  </div>
  <StatRow :stats="dowStats" />
  <TxnListCard :expenses="dowFilteredTxns" empty-text="No spending in this range." />
</template>
