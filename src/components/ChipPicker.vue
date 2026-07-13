<script setup lang="ts">
import { computed, ref } from "vue";

interface CategoryChipOption {
  label: string;
  value: string;
  color?: string;
  count?: number;
  meta?: string;
  hint?: string;
}

const props = withDefaults(
  defineProps<{
    modelValue: string | string[];
    options: CategoryChipOption[];
    multiple?: boolean;
    label?: string;
    placeholder?: string;
    defaultValues?: string[];
    clearable?: boolean;
    // When set, a search term that matches no option offers an "Add …" chip that
    // emits `create` — so a new value can be added inline instead of via a dialog.
    creatable?: boolean;
  }>(),
  {
    multiple: false,
    label: "Categories",
    placeholder: "Search categories...",
    defaultValues: () => [],
    clearable: true,
    creatable: false,
  }
);

const emit = defineEmits<{
  (e: "update:modelValue", v: string | string[]): void;
  (e: "create", v: string): void;
}>();
const search = ref("");
const trimmedSearch = computed(() => (search.value ?? "").trim());

// Offer to create only when the typed term matches no existing option (by label
// or value, case-insensitively).
const canCreate = computed(() => {
  const lower = trimmedSearch.value.toLowerCase();
  if (!props.creatable || !lower) return false;
  return !props.options.some(
    (o) => o.label.toLowerCase() === lower || o.value.toLowerCase() === lower
  );
});

function create(): void {
  if (!canCreate.value) return;
  emit("create", trimmedSearch.value);
  search.value = "";
}

const selectedValues = computed(() =>
  new Set(Array.isArray(props.modelValue) ? props.modelValue : props.modelValue ? [props.modelValue] : [])
);
const selected = computed(() => props.options.filter((o) => selectedValues.value.has(o.value)));
const filtered = computed(() => {
  // q-input `clearable` sets the model to null on X — coalesce so .trim() is safe.
  const q = (search.value ?? "").trim().toLowerCase();
  if (!q) return props.options;
  return props.options.filter(
    (o) =>
      o.label.toLowerCase().includes(q) ||
      o.value.toLowerCase().includes(q) ||
      (o.hint ?? "").toLowerCase().includes(q)
  );
});
const hasDefault = computed(() => props.defaultValues.length > 0);

function isSelected(value: string): boolean {
  return selectedValues.value.has(value);
}

function toggle(value: string): void {
  if (!props.multiple) {
    emit("update:modelValue", value);
    return;
  }
  const next = new Set(selectedValues.value);
  if (next.has(value)) next.delete(value);
  else next.add(value);
  emit("update:modelValue", [...next]);
}

function remove(value: string): void {
  if (!props.multiple) {
    if (props.clearable) emit("update:modelValue", "");
    return;
  }
  emit("update:modelValue", [...selectedValues.value].filter((v) => v !== value));
}

function clearAll(): void {
  emit("update:modelValue", props.multiple ? [] : "");
}

function resetDefault(): void {
  if (!hasDefault.value) return;
  emit("update:modelValue", props.multiple ? [...props.defaultValues] : props.defaultValues[0] ?? "");
}
</script>

<template>
  <div class="cat-picker">
    <div class="bar-head">
      <span class="cat-label">{{ label }}<template v-if="selected.length"> · {{ selected.length }}</template></span>
      <div class="bar-actions">
        <q-btn v-if="hasDefault" flat dense no-caps size="sm" color="primary" label="Reset" @click="resetDefault" />
        <q-btn v-if="clearable && selected.length" flat dense no-caps size="sm" color="primary" label="Clear" @click="clearAll" />
      </div>
    </div>

    <div v-if="multiple && selected.length" class="selected-row">
      <button
        v-for="o in selected"
        :key="`s-${o.value}`"
        type="button"
        class="cat-chip on"
        :style="{ backgroundColor: o.color || '#2B6FF0', borderColor: o.color || '#2B6FF0' }"
        @click="remove(o.value)"
      >
        {{ o.label }}<q-icon v-if="multiple || clearable" name="close" size="14px" class="q-ml-xs" />
      </button>
    </div>

    <q-input
      v-model="search"
      dense
      outlined
      rounded
      clearable
      debounce="0"
      :placeholder="placeholder"
      class="cat-search"
      @keyup.enter="create"
    >
      <template #prepend><q-icon name="search" /></template>
    </q-input>

    <div class="cat-scroll">
      <div class="chip-row">
        <button
          v-if="canCreate"
          type="button"
          class="cat-chip create-chip"
          @click="create"
        >
          <q-icon name="add" size="14px" class="q-mr-xs" />
          <span>Add “{{ trimmedSearch }}”</span>
        </button>
        <button
          v-for="o in filtered"
          :key="o.value"
          type="button"
          class="cat-chip"
          :class="{ on: isSelected(o.value) }"
          :style="isSelected(o.value)
            ? { backgroundColor: o.color || '#2B6FF0', borderColor: o.color || '#2B6FF0' }
            : { color: o.color || '#2B6FF0', borderColor: o.color || '#2B6FF0' }"
          @click="toggle(o.value)"
        >
          <q-icon v-if="isSelected(o.value)" name="check" size="14px" class="q-mr-xs" />
          <span>{{ o.label }}</span>
          <span v-if="o.meta || o.count !== undefined" class="chip-count">{{ o.meta ?? o.count }}</span>
        </button>
      </div>

      <div v-if="filtered.length === 0 && !canCreate" class="text-grey-6 text-caption q-pa-sm text-center">
        No categories match "{{ search }}".
      </div>
    </div>
  </div>
</template>

<style scoped>
.bar-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.bar-actions {
  display: flex;
  gap: 4px;
  flex: none;
}
.cat-label {
  font-size: 11px;
  font-weight: 600;
  color: #8e8e93;
  text-transform: uppercase;
  letter-spacing: 0.4px;
}
.selected-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 8px 0;
}
.cat-search {
  margin: 8px 0;
}
.cat-scroll {
  max-height: 34vh;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
}
.chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.cat-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 7px 13px;
  font-size: 13px;
  font-weight: 600;
  line-height: 1;
  background: transparent;
  border: 1.5px solid;
  border-radius: 999px;
  cursor: pointer;
  transition: transform 0.08s ease, background-color 0.15s ease, color 0.15s ease;
  user-select: none;
}
.cat-chip.on {
  color: #fff;
}
.cat-chip:active {
  transform: scale(0.94);
}
/* Inline "create" affordance — dashed so it reads as an action, not a value. */
.create-chip {
  color: #2b6ff0;
  border-color: #2b6ff0;
  border-style: dashed;
}
.chip-count {
  opacity: 0.78;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}
</style>
