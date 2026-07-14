<script setup lang="ts">
// A calendar date-range field (Airbnb-style): one tap opens a visual calendar
// you drag/tap a start→end across, instead of two native date spinners. Binds
// two "YYYY-MM-DD" strings via v-model:from / v-model:to ("" = open-ended).
import { computed, ref } from "vue";
import BottomSheet from "./BottomSheet.vue";

const props = defineProps<{ from: string; to: string; label?: string }>();

const open = ref(false);
const emit = defineEmits<{
  (e: "update:from", v: string): void;
  (e: "update:to", v: string): void;
}>();

// q-date's range value is {from,to}, or a bare "YYYY-MM-DD" for a single day,
// or null when cleared. Translate to/from our two flat string props.
const model = computed<{ from: string; to: string } | string | null>({
  get() {
    if (props.from && props.to) return { from: props.from, to: props.to };
    if (props.from) return props.from;
    return null;
  },
  set(v) {
    if (!v) {
      emit("update:from", "");
      emit("update:to", "");
    } else if (typeof v === "string") {
      emit("update:from", v);
      emit("update:to", v);
    } else {
      emit("update:from", v.from);
      emit("update:to", v.to);
    }
  },
});

function fmt(s: string): string {
  const [y, m, d] = s.split("-").map(Number);
  return new Date(y, m - 1, d).toLocaleDateString(undefined, {
    month: "short",
    day: "numeric",
    year: "numeric",
  });
}
const display = computed(() => {
  const { from, to } = props;
  if (!from && !to) return "";
  if (from && to && from !== to) return `${fmt(from)} – ${fmt(to)}`;
  return fmt(from || to);
});
function clear(): void {
  emit("update:from", "");
  emit("update:to", "");
}
</script>

<template>
  <q-input
    :model-value="display"
    :label="label"
    readonly
    dense
    outlined
    placeholder="Any dates"
    class="dr-field"
    @click="open = true"
  >
    <template #prepend><q-icon name="event" /></template>
    <template #append>
      <q-icon v-if="display" name="close" class="cursor-pointer" @click.stop="clear" />
    </template>
  </q-input>

  <BottomSheet v-model="open" :title="label || 'Select dates'">
    <div class="dr-sheet">
      <q-date v-model="model" range mask="YYYY-MM-DD" today-btn minimal class="dr-cal" />
      <div class="row justify-between items-center q-mt-sm q-px-sm">
        <q-btn flat no-caps color="grey-7" label="Clear" @click="clear" />
        <q-btn unelevated no-caps color="primary" label="Done" @click="open = false" />
      </div>
    </div>
  </BottomSheet>
</template>

<style scoped>
.dr-field {
  cursor: pointer;
}
.dr-sheet {
  display: flex;
  flex-direction: column;
  align-items: center;
}
.dr-cal {
  box-shadow: none;
  width: 100%;
  max-width: 340px;
}
</style>
