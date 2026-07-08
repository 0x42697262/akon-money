<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
import { api, type Tag } from "../lib/api";

const props = defineProps<{ modelValue: number[] }>();
const emit = defineEmits<{ (e: "update:modelValue", v: number[]): void }>();

const allTags = ref<Tag[]>([]);
const mostUsed = ref<Tag[]>([]);

const CATEGORY_ORDER = [
  "Food", "Bills", "Shopping", "Investment", "Health", "Banking", "Giving", "Other", "Custom",
];

const grouped = computed<[string, Tag[]][]>(() => {
  const groups: Record<string, Tag[]> = {};
  for (const t of allTags.value) (groups[t.category] ??= []).push(t);
  return Object.entries(groups).sort((a, b) => {
    const ia = CATEGORY_ORDER.indexOf(a[0]);
    const ib = CATEGORY_ORDER.indexOf(b[0]);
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
  <div>
    <div v-if="mostUsed.length" class="q-mb-sm">
      <div class="tag-cat-label">Most used</div>
      <div class="row q-gutter-xs">
        <q-chip
          v-for="t in mostUsed"
          :key="'m' + t.id"
          clickable
          dense
          :icon="isSelected(t.id) ? 'check' : undefined"
          :outline="!isSelected(t.id)"
          :style="isSelected(t.id) ? { backgroundColor: t.color, color: '#fff' } : { color: t.color, borderColor: t.color }"
          :label="t.name"
          @click="toggle(t.id)"
        />
      </div>
    </div>

    <div class="tag-scroll">
      <div v-for="[cat, catTags] in grouped" :key="cat" class="q-mb-xs">
        <div class="tag-cat-label">{{ cat }}</div>
        <div class="row q-gutter-xs">
          <q-chip
            v-for="t in catTags"
            :key="t.id"
            clickable
            dense
            :icon="isSelected(t.id) ? 'check' : undefined"
            :outline="!isSelected(t.id)"
            :style="isSelected(t.id) ? { backgroundColor: t.color, color: '#fff' } : { color: t.color, borderColor: t.color }"
            :label="t.name"
            @click="toggle(t.id)"
          />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.tag-scroll {
  max-height: 240px;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
}
.tag-cat-label {
  font-size: 11px;
  font-weight: 600;
  color: #8e8e93;
  margin: 6px 0 4px;
  text-transform: uppercase;
  letter-spacing: 0.4px;
}
</style>
