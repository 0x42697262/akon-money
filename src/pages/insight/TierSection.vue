<script setup lang="ts">
// Transactions inside one spending tier (from the Dashboard tier table).
import { computed } from "vue";
import { SPENDING_TIERS, type AnalyticsReport } from "../../lib/analytics";
import type { ExpenseRecord } from "../../lib/api";
import { amountOf, money, pct } from "../../lib/format";
import StatRow from "../../components/StatRow.vue";
import TxnListCard from "./TxnListCard.vue";

const props = defineProps<{ clipped: ExpenseRecord[]; report: AnalyticsReport; label: string }>();

const tierMatches = computed<ExpenseRecord[]>(() => {
  const idx = SPENDING_TIERS.findIndex((t) => t.label === props.label);
  if (idx === -1) return [];
  const min = idx === 0 ? -Infinity : SPENDING_TIERS[idx - 1].max; // exclusive
  const max = SPENDING_TIERS[idx].max; // inclusive
  return props.clipped
    .filter((e) => amountOf(e) > min && amountOf(e) <= max)
    .sort((a, b) => amountOf(b) - amountOf(a));
});
const tierStats = computed(() => {
  const total = tierMatches.value.reduce((s, e) => s + amountOf(e), 0);
  const grand = props.report.baseline.total_outflows;
  return [
    { label: "Count", value: String(tierMatches.value.length) },
    { label: "Total", value: money(total) },
    { label: "Avg", value: money(tierMatches.value.length ? total / tierMatches.value.length : 0) },
    { label: "Share", value: pct(grand ? (total / grand) * 100 : 0, 0) },
  ];
});
</script>

<template>
  <StatRow :stats="tierStats" />
  <TxnListCard :expenses="tierMatches" empty-text="No transactions in this tier." overflow-noun="largest" />
</template>
