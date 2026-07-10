<script setup lang="ts">
// The biggest individual transactions in the range.
import { computed } from "vue";
import type { ExpenseRecord } from "../../lib/api";
import { amountOf } from "../../lib/format";
import TxnListCard from "./TxnListCard.vue";

const props = defineProps<{ clipped: ExpenseRecord[] }>();

const biggestTxns = computed(() =>
  [...props.clipped].sort((a, b) => amountOf(b) - amountOf(a)).slice(0, 100)
);
</script>

<template>
  <TxnListCard :expenses="biggestTxns" empty-text="No transactions in this range." />
</template>
