// Shared Chart.js option objects and helpers. Pages compose these instead of
// re-declaring the same responsive/no-animation/legend boilerplate per chart.

import type { ActiveElement, Chart, ChartEvent, ChartOptions } from "chart.js";

/** Bottom legend with compact boxes — the app's standard multi-series legend. */
export const LEGEND_BOTTOM = {
  legend: {
    position: "bottom" as const,
    labels: { boxWidth: 12, font: { size: 10 } },
  },
};

/** Plain vertical bars, no legend. */
export const barOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { grid: { display: false } }, y: { beginAtZero: true } },
  plugins: { legend: { display: false } },
};

/** Horizontal ranking bars, no legend. */
export const horizontalBarOptions: ChartOptions<"bar"> = {
  indexAxis: "y",
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { beginAtZero: true }, y: { grid: { display: false } } },
  plugins: { legend: { display: false } },
};

/** Compact distribution histogram (few x ticks, no legend). */
export const histogramOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: {
    x: { ticks: { maxRotation: 0, autoSkip: true, maxTicksLimit: 4 }, grid: { display: false } },
  },
  plugins: { legend: { display: false } },
};

/** Bars on the left axis + a percentage line on the right axis. */
export const dualAxisBarOptions: ChartOptions<"bar"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: {
    x: { grid: { display: false } },
    y: { beginAtZero: true, position: "left" },
    y1: {
      beginAtZero: true,
      position: "right",
      grid: { drawOnChartArea: false },
      ticks: { callback: (v) => `${v}%` },
    },
  },
  plugins: { ...LEGEND_BOTTOM },
};

/** Multi-series line (forecast/pace charts): bottom legend, capped x ticks. */
export const projectionLineOptions: ChartOptions<"line"> = {
  responsive: true,
  maintainAspectRatio: false,
  animation: false,
  scales: { x: { ticks: { maxTicksLimit: 8 }, grid: { display: false } }, y: { beginAtZero: true } },
  plugins: { ...LEGEND_BOTTOM },
};

/** `onHover` handler: pointer cursor over tappable chart elements. */
export function hoverPointer(event: ChartEvent, _elements: ActiveElement[], chart: Chart): void {
  const native = event.native;
  if (!(native?.target instanceof HTMLElement)) return;
  const hit = chart.getElementsAtEventForMode(native, "nearest", { intersect: true }, false);
  native.target.style.cursor = hit.length > 0 ? "pointer" : "default";
}

/** Heat-cell background whose opacity scales with count (rgb as "r,g,b"). */
export function heatStyle(count: number, max: number, color = "255,59,48"): Record<string, string> {
  const alpha = count === 0 ? 0.05 : 0.18 + (count / max) * 0.72;
  return { background: `rgba(${color}, ${alpha})` };
}
