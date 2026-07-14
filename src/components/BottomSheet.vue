<script setup lang="ts">
// Modal bottom sheet: the app's touch-first replacement for dropdown menus and
// popovers. Slides up from the bottom (q-dialog position="bottom") with a grab
// handle, an optional title, and a scrollable body slot.
//
// iOS-style drag-to-dismiss: press the handle/header and drag DOWN to slide the
// sheet away. Release past a distance or with enough downward velocity dismisses
// it; otherwise it springs back. The scrollable body is untouched, so lists still
// scroll normally.
import { computed, ref, watch } from "vue";

const props = withDefaults(
  defineProps<{ modelValue: boolean; title?: string }>(),
  { title: "" }
);
const emit = defineEmits<{ (e: "update:modelValue", v: boolean): void }>();

const show = computed({
  get: () => props.modelValue,
  set: (v) => emit("update:modelValue", v),
});

const DISMISS_DISTANCE = 110; // px dragged before a release dismisses
const DISMISS_VELOCITY = 0.6; // px/ms downward flick that dismisses regardless

const drag = ref(0); // current downward offset in px (never negative)
const dragging = ref(false);
let startY = 0;
let lastY = 0;
let lastT = 0;
let velocity = 0;

const cardStyle = computed(() => ({
  transform: `translateY(${drag.value}px)`,
  transition: dragging.value ? "none" : "transform 0.25s cubic-bezier(0.4, 0, 0.2, 1)",
}));

function onDown(e: PointerEvent): void {
  dragging.value = true;
  startY = lastY = e.clientY;
  lastT = e.timeStamp;
  velocity = 0;
  (e.currentTarget as HTMLElement).setPointerCapture?.(e.pointerId);
}
function onMove(e: PointerEvent): void {
  if (!dragging.value) return;
  drag.value = Math.max(0, e.clientY - startY);
  const dt = e.timeStamp - lastT;
  if (dt > 0) velocity = (e.clientY - lastY) / dt;
  lastY = e.clientY;
  lastT = e.timeStamp;
}
function onUp(): void {
  if (!dragging.value) return;
  dragging.value = false;
  if (drag.value > DISMISS_DISTANCE || velocity > DISMISS_VELOCITY) {
    show.value = false; // q-dialog plays its own leave; transform is reset below
  } else {
    drag.value = 0; // spring back
  }
}

// Clear the offset when the sheet (re)opens; and after a dismiss animation so the
// next open starts flush at the bottom.
watch(show, (v) => {
  if (v) drag.value = 0;
  else window.setTimeout(() => (drag.value = 0), 300);
});
</script>

<template>
  <q-dialog v-model="show" position="bottom">
    <q-card class="sheet-card" :style="cardStyle">
      <div
        class="sheet-drag"
        @pointerdown="onDown"
        @pointermove="onMove"
        @pointerup="onUp"
        @pointercancel="onUp"
      >
        <div class="sheet-handle" />
        <div v-if="title" class="sheet-title">{{ title }}</div>
      </div>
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
  will-change: transform;
}
/* The grab zone: handle + title. `touch-action: none` so a vertical drag here
   moves the sheet instead of scrolling the page. */
.sheet-drag {
  flex: 0 0 auto;
  touch-action: none;
  cursor: grab;
  user-select: none;
  padding-top: 2px;
}
.sheet-drag:active {
  cursor: grabbing;
}
.sheet-handle {
  width: 40px;
  height: 5px;
  border-radius: 999px;
  background: rgba(0, 0, 0, 0.2);
  margin: 8px auto 4px;
}
.sheet-title {
  font-weight: 600;
  font-size: 15px;
  text-align: center;
  padding: 4px 16px 8px;
}
.sheet-body {
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  padding: 4px 6px 6px;
}
</style>
