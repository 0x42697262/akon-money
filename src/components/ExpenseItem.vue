<script setup lang="ts">
import { ref } from "vue";
import type { ExpenseRecord } from "../lib/api";

withDefaults(
  defineProps<{
    expense: ExpenseRecord;
    showMenu?: boolean;
    divided?: boolean;
    showId?: boolean;
  }>(),
  { showMenu: true, divided: false, showId: false }
);
const emit = defineEmits<{
  (e: "edit", v: ExpenseRecord): void;
  (e: "delete", v: ExpenseRecord): void;
}>();

const expanded = ref(false);

// Legacy rows may only have `description`; new rows use `notes`.
function noteOf(e: ExpenseRecord): string {
  return e.notes || e.description;
}
function formatDate(iso: string): string {
  return new Date(iso).toLocaleDateString(undefined, {
    month: "short",
    day: "numeric",
    year: "numeric",
  });
}
</script>

<template>
  <div class="exp-item" :class="{ 'exp-sep': divided }" @click="expanded = !expanded">
    <div class="exp-main">
      <div class="exp-tags">
        <template v-if="expense.tags.length">
          <q-badge
            v-for="t in expense.tags"
            :key="t.id"
            :style="{ backgroundColor: t.color }"
            :label="t.name"
            class="exp-badge"
          />
        </template>
        <span v-else class="text-grey-6 text-caption">Untagged</span>
      </div>
      <div class="exp-amount">{{ expense.amount_display }}</div>
      <q-btn
        v-if="showMenu"
        flat
        round
        dense
        size="sm"
        icon="more_vert"
        class="exp-menu"
        @click.stop
      >
        <q-menu>
          <q-list style="min-width: 120px">
            <q-item v-close-popup clickable @click="emit('edit', expense)">
              <q-item-section>Edit</q-item-section>
            </q-item>
            <q-item v-close-popup clickable @click="emit('delete', expense)">
              <q-item-section class="text-negative">Delete</q-item-section>
            </q-item>
          </q-list>
        </q-menu>
      </q-btn>
    </div>
    <div v-if="showId" class="exp-id">Transaction ID: {{ expense.id }}</div>
    <div class="exp-date">{{ formatDate(expense.spent_at) }}</div>
    <div v-if="noteOf(expense)" class="exp-note" :class="{ clamp: !expanded }">
      {{ noteOf(expense) }}
    </div>
  </div>
</template>

<style scoped>
.exp-item {
  padding: 8px 12px;
  cursor: pointer;
}
.exp-sep {
  border-top: 1px solid rgba(0, 0, 0, 0.06);
}
.exp-main {
  display: flex;
  align-items: center;
  gap: 8px;
}
.exp-tags {
  flex: 1;
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  min-width: 0;
}
.exp-badge {
  font-size: 11px;
}
.exp-amount {
  font-weight: 700;
  white-space: nowrap;
}
.exp-menu {
  color: #8e8e93;
}
.exp-date {
  font-size: 11px;
  color: #8e8e93;
  margin-top: 2px;
}
.exp-id {
  font-size: 11px;
  color: #8e8e93;
  margin-top: 2px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}
.exp-note {
  font-size: 12px;
  color: #6b6b70;
  margin-top: 2px;
}
.exp-note.clamp {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>
