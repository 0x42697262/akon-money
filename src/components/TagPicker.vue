<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
import { api, type Tag } from "../lib/api";
import { useCategoriesStore } from "../stores/categories";

const { ordered: orderedCategories } = useCategoriesStore();

const props = defineProps<{ modelValue: number[] }>();
const emit = defineEmits<{ (e: "update:modelValue", v: number[]): void }>();

const allTags = ref<Tag[]>([]);
const mostUsed = ref<Tag[]>([]);
const search = ref("");

const byId = computed(() => new Map(allTags.value.map((t) => [t.id, t])));
const selected = computed<Tag[]>(() =>
  props.modelValue.map((id) => byId.value.get(id)).filter((t): t is Tag => !!t)
);

const filtered = computed<Tag[]>(() => {
  // q-input `clearable` sets the model to null on X — coalesce so .trim() is safe.
  const q = (search.value ?? "").trim().toLowerCase();
  if (!q) return allTags.value;
  return allTags.value.filter(
    (t) => t.name.toLowerCase().includes(q) || t.category.toLowerCase().includes(q)
  );
});

const grouped = computed<[string, Tag[]][]>(() => {
  const order = orderedCategories(allTags.value.map((t) => t.category));
  const groups: Record<string, Tag[]> = {};
  for (const t of filtered.value) (groups[t.category] ??= []).push(t);
  return Object.entries(groups).sort((a, b) => {
    const ia = order.indexOf(a[0]);
    const ib = order.indexOf(b[0]);
    return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib);
  });
});

function isSelected(id: number): boolean {
  return props.modelValue.includes(id);
}
function toggle(id: number): void {
  emit(
    "update:modelValue",
    isSelected(id) ? props.modelValue.filter((x) => x !== id) : [...props.modelValue, id]
  );
}
function clearAll(): void {
  emit("update:modelValue", []);
}

onMounted(async () => {
  try {
    allTags.value = await api.listTags();
    mostUsed.value = await api.mostUsedTags(8);
  } catch {
    /* non-fatal */
  }
});
</script>

<template>
  <div class="tag-picker">
    <!-- What's picked, up top, with one-tap removal -->
    <div v-if="selected.length" class="selected-bar">
      <div class="bar-head">
        <span class="tag-cat-label">Selected · {{ selected.length }}</span>
        <q-btn flat dense no-caps size="sm" color="primary" label="Clear" @click="clearAll" />
      </div>
      <div class="chip-row">
        <button
          v-for="t in selected"
          :key="'s' + t.id"
          type="button"
          class="tp-chip on"
          :style="{ backgroundColor: t.color, borderColor: t.color }"
          @click="toggle(t.id)"
        >
          {{ t.name }}<q-icon name="close" size="14px" class="q-ml-xs" />
        </button>
      </div>
    </div>

    <q-input
      v-model="search"
      dense
      outlined
      rounded
      clearable
      debounce="0"
      placeholder="Search tags…"
      class="tp-search"
    >
      <template #prepend><q-icon name="search" /></template>
    </q-input>

    <div class="tag-scroll">
      <div v-if="!search && mostUsed.length" class="q-mb-sm">
        <div class="tag-cat-label">Most used</div>
        <div class="chip-row">
          <button
            v-for="t in mostUsed"
            :key="'m' + t.id"
            type="button"
            class="tp-chip"
            :class="{ on: isSelected(t.id) }"
            :style="isSelected(t.id)
              ? { backgroundColor: t.color, borderColor: t.color }
              : { color: t.color, borderColor: t.color }"
            @click="toggle(t.id)"
          >
            <q-icon v-if="isSelected(t.id)" name="check" size="14px" class="q-mr-xs" />{{ t.name }}
          </button>
        </div>
      </div>

      <div v-for="[cat, catTags] in grouped" :key="cat" class="q-mb-xs">
        <div class="tag-cat-label">{{ cat }}</div>
        <div class="chip-row">
          <button
            v-for="t in catTags"
            :key="t.id"
            type="button"
            class="tp-chip"
            :class="{ on: isSelected(t.id) }"
            :style="isSelected(t.id)
              ? { backgroundColor: t.color, borderColor: t.color }
              : { color: t.color, borderColor: t.color }"
            @click="toggle(t.id)"
          >
            <q-icon v-if="isSelected(t.id)" name="check" size="14px" class="q-mr-xs" />{{ t.name }}
          </button>
        </div>
      </div>

      <div v-if="grouped.length === 0" class="text-grey-6 text-caption q-pa-sm text-center">
        No tags match “{{ search }}”.
      </div>
    </div>
  </div>
</template>

<style scoped>
.tp-search {
  margin-bottom: 8px;
}
.selected-bar {
  margin-bottom: 8px;
}
.bar-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.tag-scroll {
  max-height: 42vh;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
}
.tag-cat-label {
  font-size: 11px;
  font-weight: 600;
  color: #8e8e93;
  margin: 8px 0 6px;
  text-transform: uppercase;
  letter-spacing: 0.4px;
}
.chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
/* Bigger, finger-friendly toggle chips with a fluid press/select feel. */
.tp-chip {
  display: inline-flex;
  align-items: center;
  padding: 7px 14px;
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
.tp-chip.on {
  color: #fff;
}
.tp-chip:active {
  transform: scale(0.94);
}
</style>
