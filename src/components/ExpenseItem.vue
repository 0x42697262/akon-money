<script setup lang="ts">
import { ref, computed } from "vue";
import type { ExpenseRecord, Tag } from "../lib/api";
import BottomSheet from "./BottomSheet.vue";

const props = withDefaults(
  defineProps<{
    expense: ExpenseRecord;
    showMenu?: boolean;
    divided?: boolean;
    showId?: boolean;
    // In a breakdown, show only the badge(s) for the focused category/tag
    // instead of every tag on the expense.
    focus?: { dim: "category" | "tag"; name: string } | null;
    // Selection mode (History bulk edit): show a checkbox and make a row tap
    // toggle selection instead of expanding the note.
    selectable?: boolean;
    selected?: boolean;
  }>(),
  { showMenu: true, divided: false, showId: false, focus: null, selectable: false, selected: false }
);

// Badges to render: all tags, unless a breakdown asked to focus one.
const shownTags = computed<Tag[]>(() => {
  const f = props.focus;
  if (!f) return props.expense.tags;
  return props.expense.tags.filter((t) => (f.dim === "category" ? t.category : t.name) === f.name);
});
const emit = defineEmits<{
  (e: "edit", v: ExpenseRecord): void;
  (e: "delete", v: ExpenseRecord): void;
  (e: "toggle-select", v: ExpenseRecord): void;
}>();

const expanded = ref(false);
const showActions = ref(false);

function onRowClick(): void {
  if (props.selectable) emit("toggle-select", props.expense);
  else expanded.value = !expanded.value;
}

function formatDate(iso: string): string {
  const dt = new Date(iso);
  const date = dt.toLocaleDateString(undefined, {
    month: "short",
    day: "numeric",
    year: "numeric",
  });
  const time = `${String(dt.getHours()).padStart(2, "0")}:${String(dt.getMinutes()).padStart(2, "0")}`;
  return `${date} · ${time}`;
}
</script>

<template>
  <div
    class="exp-item"
    :class="{ 'exp-sep': divided, 'exp-selected': selectable && selected }"
    @click="onRowClick"
  >
    <div class="exp-main">
      <q-checkbox
        v-if="selectable"
        :model-value="selected"
        dense
        class="exp-check"
        @click.stop
        @update:model-value="emit('toggle-select', expense)"
      />
      <div class="exp-tags">
        <template v-if="shownTags.length">
          <q-badge
            v-for="t in shownTags"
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
        v-if="showMenu && !selectable"
        flat
        round
        dense
        size="sm"
        icon="more_vert"
        class="exp-menu"
        @click.stop="showActions = true"
      />
    </div>
    <div v-if="showId" class="exp-id">Transaction ID: {{ expense.id }}</div>
    <div class="exp-date">{{ formatDate(expense.spent_at) }}</div>
    <div v-if="expense.notes" class="exp-note" :class="{ clamp: !expanded }">
      {{ expense.notes }}
    </div>

    <BottomSheet v-model="showActions">
      <q-list>
        <q-item v-close-popup clickable class="sheet-action" @click="emit('edit', expense)">
          <q-item-section avatar><q-icon name="edit" /></q-item-section>
          <q-item-section>Edit</q-item-section>
        </q-item>
        <q-item v-close-popup clickable class="sheet-action" @click="emit('delete', expense)">
          <q-item-section avatar><q-icon name="delete" color="negative" /></q-item-section>
          <q-item-section class="text-negative">Delete</q-item-section>
        </q-item>
      </q-list>
    </BottomSheet>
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
.exp-selected {
  background: rgba(43, 111, 240, 0.08);
}
.exp-check {
  margin: -4px 0;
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
