<script setup lang="ts">
// A super-category (donut slice in Category mode): member tags ranked, then
// every transaction in the category. Tag rows drill into the tag breakdown.
import { computed } from "vue";
import type { AnalyticsReport } from "../../lib/analytics";
import type { ExpenseRecord } from "../../lib/api";
import { amountOf, money, pct } from "../../lib/format";
import StatRow from "../../components/StatRow.vue";
import RankRow from "../../components/RankRow.vue";
import TxnListCard from "./TxnListCard.vue";

const props = defineProps<{ clipped: ExpenseRecord[]; report: AnalyticsReport; name: string }>();
const emit = defineEmits<{ (e: "drill", kind: string, extra: Record<string, string>): void }>();

interface MemberTag {
  name: string;
  total: number;
  count: number;
  color: string;
  is_transfer: boolean;
}
const memberTags = computed<MemberTag[]>(() => {
  const map = new Map<string, MemberTag>();
  for (const e of props.clipped) {
    const amt = amountOf(e); // tags are labels — full amount, no split
    for (const t of e.tags) {
      if (t.category !== props.name) continue;
      const m = map.get(t.name) ?? { name: t.name, total: 0, count: 0, color: t.color, is_transfer: t.is_transfer };
      m.total += amt;
      m.count += 1;
      map.set(t.name, m);
    }
  }
  return [...map.values()].sort((a, b) => b.total - a.total);
});
const superTxns = computed(() =>
  props.clipped
    .filter((e) => e.tags.some((t) => t.category === props.name))
    .sort((a, b) => b.spent_at.localeCompare(a.spent_at))
);
const superStats = computed(() => {
  const total = memberTags.value.reduce((s, m) => s + m.total, 0);
  const grand = props.report.baseline.total_outflows;
  return [
    { label: "Total", value: money(total) },
    { label: "Share", value: pct(grand ? (total / grand) * 100 : 0, 0) },
    { label: "Tags", value: String(memberTags.value.length) },
    { label: "Txns", value: String(superTxns.value.length) },
  ];
});
</script>

<template>
  <StatRow :stats="superStats" />

  <div v-if="memberTags.length" class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Tags in this category</div>
    <RankRow
      v-for="m in memberTags"
      :key="m.name"
      :color="m.color"
      :name="m.name"
      :mid="String(m.count)"
      :value="money(m.total)"
      :transfer="m.is_transfer"
      chevron
      tappable
      @click="emit('drill', 'category', { name: m.name })"
    />
  </div>

  <TxnListCard
    :expenses="superTxns"
    empty-text="No transactions in this category."
    label="Transactions"
    :focus="{ dim: 'category', name }"
  />
</template>
