<script setup lang="ts">
// Spending days ranked by total; each row expands lazily to its transactions.
import { computed, ref } from "vue";
import { localDateKey, type AnalyticsReport } from "../../lib/analytics";
import type { ExpenseRecord } from "../../lib/api";
import { amountOf, longDate, money } from "../../lib/format";
import ExpenseItem from "../../components/ExpenseItem.vue";

const props = defineProps<{ clipped: ExpenseRecord[]; report: AnalyticsReport }>();

// Only the expanded row renders its transactions — keeps thousands of rows out
// of the DOM.
const openKey = ref<string | null>(null);

const rankedDays = computed(() =>
  [...props.report.daily].sort((a, b) => b.total - a.total).slice(0, 100)
);
function dayTxns(dateKey: string): ExpenseRecord[] {
  return props.clipped
    .filter((e) => localDateKey(e.spent_at) === dateKey)
    .sort((a, b) => amountOf(b) - amountOf(a));
}
</script>

<template>
  <div v-if="rankedDays.length === 0" class="card q-pa-lg text-center text-grey-6">
    No spending days in this range.
  </div>
  <q-list v-else class="card q-mb-md" separator>
    <q-expansion-item
      v-for="(d, i) in rankedDays"
      :key="d.key"
      :model-value="openKey === d.key"
      @update:model-value="(v: boolean) => (openKey = v ? d.key : null)"
    >
      <template #header>
        <q-item-section avatar>
          <div class="day-rank">#{{ i + 1 }}</div>
        </q-item-section>
        <q-item-section>
          <q-item-label>{{ longDate(d.key) }}</q-item-label>
          <q-item-label caption>{{ d.count }} transaction(s)</q-item-label>
        </q-item-section>
        <q-item-section side>
          <span class="day-total">{{ money(d.total) }}</span>
        </q-item-section>
      </template>
      <div v-if="openKey === d.key" class="day-body">
        <ExpenseItem
          v-for="(e, j) in dayTxns(d.key)"
          :key="e.id"
          :expense="e"
          :show-menu="false"
          :divided="j > 0"
        />
      </div>
    </q-expansion-item>
  </q-list>
</template>

<style scoped>
.day-rank {
  font-size: 12px;
  font-weight: 700;
  color: #8e8e93;
  font-variant-numeric: tabular-nums;
}
.day-total {
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: #1c1c1e;
}
.day-body {
  background: rgba(0, 0, 0, 0.02);
  padding: 0 4px;
}
</style>
