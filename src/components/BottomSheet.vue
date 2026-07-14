<script setup lang="ts">
// Modal bottom sheet: the app's touch-first replacement for dropdown menus and
// popovers. Slides up from the bottom (q-dialog position="bottom") with a grab
// handle, an optional title, and a scrollable body slot. Dismisses on backdrop
// tap or swipe-down, like a native sheet.
import { computed } from "vue";

const props = withDefaults(
  defineProps<{ modelValue: boolean; title?: string }>(),
  { title: "" }
);
const emit = defineEmits<{ (e: "update:modelValue", v: boolean): void }>();

const show = computed({
  get: () => props.modelValue,
  set: (v) => emit("update:modelValue", v),
});
</script>

<template>
  <q-dialog v-model="show" position="bottom">
    <q-card class="sheet-card">
      <div class="sheet-handle" />
      <div v-if="title" class="sheet-title">{{ title }}</div>
      <div class="sheet-body">
        <slot :close="() => (show = false)" />
      </div>
    </q-card>
  </q-dialog>
</template>

<style scoped>
.sheet-card {
  width: 100%;
  max-width: 640px;
  margin: 0 auto;
  border-top-left-radius: 18px;
  border-top-right-radius: 18px;
  /* Respect the phone's home-indicator inset so the last row isn't clipped. */
  padding-bottom: max(10px, env(safe-area-inset-bottom));
  max-height: 88vh;
  display: flex;
  flex-direction: column;
}
.sheet-handle {
  width: 40px;
  height: 4px;
  border-radius: 999px;
  background: rgba(0, 0, 0, 0.18);
  margin: 8px auto 4px;
  flex: 0 0 auto;
}
.sheet-title {
  font-weight: 600;
  font-size: 15px;
  text-align: center;
  padding: 4px 16px 8px;
  flex: 0 0 auto;
}
.sheet-body {
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  padding: 4px 6px 6px;
}
</style>
