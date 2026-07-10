<script setup lang="ts">
// Capped, read-only transaction list used by every Insight section: an empty
// card when there's nothing, otherwise a card of ExpenseItems plus a
// "showing N of M" footer past the cap.
import type { ExpenseRecord } from "../../lib/api";
import ExpenseItem from "../../components/ExpenseItem.vue";

withDefaults(
  defineProps<{
    expenses: ExpenseRecord[];
    emptyText: string;
    cap?: number;
    /** How the capped subset was chosen, for the footer ("most recent", "largest"). */
    overflowNoun?: string;
    focus?: { dim: "tag" | "category"; name: string };
    label?: string;
  }>(),
  { cap: 200, overflowNoun: "most recent" }
);
</script>

<template>
  <div v-if="expenses.length === 0" class="card q-pa-lg text-center text-grey-6">
    {{ emptyText }}
  </div>
  <template v-else>
    <div v-if="label" class="metric-label q-mb-xs q-ml-xs">{{ label }}</div>
    <div class="card q-mb-md">
      <ExpenseItem
        v-for="(e, i) in expenses.slice(0, cap)"
        :key="e.id"
        :expense="e"
        :show-menu="false"
        :divided="i > 0"
        :focus="focus"
      />
    </div>
    <div v-if="expenses.length > cap" class="text-caption text-grey-6 text-center q-mb-md">
      Showing the {{ cap }} {{ overflowNoun }} of {{ expenses.length }} transactions.
    </div>
  </template>
</template>
