<script setup lang="ts">
// A single-series bar chart whose bars act as a tri-state filter. Tapping a bar
// cycles it off → include → exclude → off (see lib/tri-filter): included bars
// stay full color, excluded bars get a red wash + border, and the rest fade when
// any include is active. The parent binds v-model to a TriFilter of bucket keys
// and filters its transaction list with triMatchesKey.
import { computed } from "vue";
import { Bar } from "vue-chartjs";
import type { ChartData, ChartOptions } from "chart.js";
import { hoverPointer } from "../lib/chart-options";
import { cycleTri, triStateOf, type TriFilter } from "../lib/tri-filter";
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
    modelValue: TriFilter<string>;
    accent?: string;
  }>(),
  { accent: "#2B6FF0" }
);
const emit = defineEmits<{ (e: "update:modelValue", v: TriFilter<string>): void }>();

const EXCLUDE_FILL = "rgba(255,59,48,0.30)";
const EXCLUDE_BORDER = "#FF3B30";

/** Full color for on bars; a faded wash for off. */
function shade(hex: string, on: boolean): string {
  if (on) return hex;
  return /^#[0-9a-fA-F]{6}$/.test(hex) ? `${hex}3D` : "rgba(142,142,147,0.24)";
}
const data = computed<ChartData<"bar">>(() => {
  const f = props.modelValue;
  const anyInclude = f.include.length > 0;
  return {
    labels: props.buckets.map((b) => b.label),
    datasets: [
      {
        label: "Spend",
        data: props.buckets.map((b) => b.total),
        backgroundColor: props.buckets.map((b) => {
          const st = triStateOf(f, b.key);
          if (st === "exclude") return EXCLUDE_FILL;
          // Full when explicitly included, or when no include is active (show all).
          return shade(b.color || props.accent, st === "include" || !anyInclude);
        }),
        borderColor: props.buckets.map((b) =>
          triStateOf(f, b.key) === "exclude" ? EXCLUDE_BORDER : "transparent"
        ),
        borderWidth: props.buckets.map((b) =>
          triStateOf(f, b.key) === "exclude" ? 1.5 : 0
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
    emit("update:modelValue", cycleTri(props.modelValue, key));
  },
  onHover: hoverPointer,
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
