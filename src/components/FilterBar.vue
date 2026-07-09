<script setup lang="ts">
// A single-series bar chart whose bars act as a filter. Tapping a bar toggles
// it in/out of the selection (others fade); an empty selection means "all".
// Supports selecting several bars at once. The parent binds v-model to the
// array of selected bucket keys and filters its transaction list accordingly.
import { computed } from "vue";
import { Bar } from "vue-chartjs";
import type { ChartData, ChartOptions } from "chart.js";
import "../lib/charts";

interface Bucket {
  key: string;
  label: string;
  total: number;
  color?: string;
}
const props = withDefaults(
  defineProps<{
    buckets: Bucket[];
    modelValue: string[];
    accent?: string;
  }>(),
  { accent: "#2B6FF0" }
);
const emit = defineEmits<{ (e: "update:modelValue", v: string[]): void }>();

/** Full color for selected bars (or all bars when nothing is selected); a
 *  faded wash for the rest. */
function shade(hex: string, on: boolean): string {
  if (on) return hex;
  return /^#[0-9a-fA-F]{6}$/.test(hex) ? `${hex}3D` : "rgba(142,142,147,0.24)";
}
const data = computed<ChartData<"bar">>(() => {
  const sel = new Set(props.modelValue);
  const showAll = sel.size === 0;
  return {
    labels: props.buckets.map((b) => b.label),
    datasets: [
      {
        label: "Spend",
        data: props.buckets.map((b) => b.total),
        backgroundColor: props.buckets.map((b) =>
          shade(b.color || props.accent, showAll || sel.has(b.key))
        ),
        borderRadius: 4,
      },
    ],
  };
});
const options: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { grid: { display: false } } },
  plugins: { legend: { display: false } },
  onClick(event, _elements, chart) {
    if (!event.native) return;
    const hit = chart.getElementsAtEventForMode(event.native, "nearest", { intersect: true }, false);
    if (hit.length === 0) return;
    const key = props.buckets[hit[0].index]?.key;
    if (key == null) return;
    const sel = new Set(props.modelValue);
    if (sel.has(key)) sel.delete(key);
    else sel.add(key);
    emit("update:modelValue", [...sel]);
  },
  onHover(event, _elements, chart) {
    const native = event.native;
    if (!(native?.target instanceof HTMLElement)) return;
    const hit = chart.getElementsAtEventForMode(native, "nearest", { intersect: true }, false);
    native.target.style.cursor = hit.length > 0 ? "pointer" : "default";
  },
};
</script>

<template>
  <div class="fb-box"><Bar :data="data" :options="options" /></div>
</template>

<style scoped>
.fb-box {
  position: relative;
  height: 200px;
}
</style>
