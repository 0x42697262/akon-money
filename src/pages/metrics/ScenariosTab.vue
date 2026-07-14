<script setup lang="ts">
// What-if scenarios: preset cards, the rule builder, comparison/cumulative/
// compound charts, goal timeline, reverse solver, and saved scenarios
// (persisted by the shell).
import { computed, ref, toRef, watch } from "vue";
import { Bar, Line } from "vue-chartjs";
import type { ChartData } from "chart.js";
import { barOptions, horizontalBarOptions, projectionLineOptions } from "../../lib/chart-options";
import { money, monthShort } from "../../lib/format";
import { debugLog } from "../../lib/debug-log";
import { addMonths } from "../../lib/stats";
import {
  applyScenario,
  type ExtendedMetricsReport,
  type ScenarioRule,
  type ScenarioRuleType,
} from "../../lib/extended-metrics";
import ChipPicker from "../../components/ChipPicker.vue";
import SelectSheet from "../../components/SelectSheet.vue";
import type { SavedScenario } from "./types";
import "../../lib/charts";

type RuleInputType = "multiplier" | "cap-monthly" | "zero-months";

const props = defineProps<{ report: ExtendedMetricsReport }>();
const report = toRef(props, "report");

const saved = defineModel<SavedScenario[]>("saved", { required: true });

const scenarioRules = ref<ScenarioRule[]>([]);
const scenarioName = ref("");
const ruleCategory = ref("");
const ruleType = ref<RuleInputType>("multiplier");
const ruleValue = ref<number>(50);
const targetSavings = ref("");
const goalAmount = ref("");
const currentMonthlySavings = ref("");
const ruleTypeOptions: { label: string; value: RuleInputType }[] = [
  { label: "Multiply by %", value: "multiplier" },
  { label: "Monthly cap", value: "cap-monthly" },
  { label: "Zero months", value: "zero-months" },
];
const scenarioCategoryOptions = computed(() => report.value.scenarios.categories.map((c) => ({
  label: c.category,
  value: c.category,
  color: c.color,
  meta: `${money(c.baselineMonthly)}/mo`,
  hint: `${Math.round(c.baselineMonthly)} projected monthly`,
})));
const ruleCategoryModel = computed<string | string[]>({
  get: () => ruleCategory.value,
  set: (v) => {
    ruleCategory.value = Array.isArray(v) ? v[0] ?? "" : v;
  },
});
watch(scenarioCategoryOptions, (opts) => {
  if (!ruleCategory.value && opts[0]) ruleCategory.value = opts[0].value;
}, { immediate: true });

const scenarioImpact = computed(() => applyScenario(report.value.scenarios.categories, scenarioRules.value));
const scenarioComparisonData = computed<ChartData<"bar", number[], string>>(() => {
  const rows = scenarioImpact.value.categories.filter((c) => c.savings > 0).slice(0, 8);
  return {
    labels: rows.map((r) => r.category),
    datasets: [
      { label: "Baseline", data: rows.map((r) => r.baselineAnnual), backgroundColor: "#D1D1D6", borderRadius: 4 },
      { label: "Scenario", data: rows.map((r) => r.scenarioAnnual), backgroundColor: "#34C759", borderRadius: 4 },
    ],
  };
});
const scenarioCumulativeData = computed<ChartData<"line", number[], string>>(() => {
  const actual = report.value.projection.actual;
  const start = report.value.projection.nextMonth?.month ?? actual[actual.length - 1]?.month ?? "2026-01";
  const labels = Array.from({ length: 12 }, (_, i) => monthShort(addMonths(start, i)));
  const baselineMonthly = scenarioImpact.value.baselineAnnual / 12;
  const scenarioMonthly = scenarioImpact.value.scenarioAnnual / 12;
  return {
    labels,
    datasets: [
      { label: "Baseline cumulative", data: labels.map((_, i) => baselineMonthly * (i + 1)), borderColor: "#8E8E93", borderDash: [4, 4], backgroundColor: "transparent", pointRadius: 0 },
      { label: "Scenario cumulative", data: labels.map((_, i) => scenarioMonthly * (i + 1)), borderColor: "#34C759", backgroundColor: "rgba(52,199,89,0.12)", fill: true, pointRadius: 0 },
    ],
  };
});
const compoundData = computed<ChartData<"bar", number[], string>>(() => ({
  labels: scenarioImpact.value.compound.map((c) => `Year ${c.year}`),
  datasets: [{ label: "Invested at 6%", data: scenarioImpact.value.compound.map((c) => c.value), backgroundColor: "#34C759", borderRadius: 4 }],
}));
const goalTimeline = computed(() => {
  const goal = Number(goalAmount.value);
  const current = Number(currentMonthlySavings.value);
  if (goal <= 0 || current <= 0) return null;
  const scenarioMonthly = current + scenarioImpact.value.savings / 12;
  return { baselineMonths: Math.ceil(goal / current), scenarioMonths: Math.ceil(goal / scenarioMonthly) };
});
const reverseSolver = computed(() => {
  const target = Number(targetSavings.value);
  if (target <= 0) return { rules: [] as ScenarioRule[], achieved: 0 };
  const rules: ScenarioRule[] = [];
  let remaining = target;
  for (const c of report.value.scenarios.categories) {
    if (remaining <= 0) break;
    const maxSavings = c.baselineAnnual * 0.5;
    const savings = Math.min(remaining, maxSavings);
    const multiplier = c.baselineAnnual > 0 ? 1 - savings / c.baselineAnnual : 1;
    rules.push({ category: c.category, type: "multiplier", value: Math.max(0.5, multiplier) });
    remaining -= savings;
  }
  return { rules, achieved: target - Math.max(0, remaining) };
});

function ruleText(rule: ScenarioRule): string {
  if (rule.type === "multiplier") return `${rule.category} ×${rule.value.toFixed(2)}`;
  if (rule.type === "cap-monthly") return `${rule.category} capped at ${money(rule.value)}/mo`;
  return `${rule.category} zero for ${rule.value} mo`;
}

function addRule(): void {
  if (!ruleCategory.value) return;
  const value = ruleType.value === "multiplier" ? Math.max(0, Math.min(100, ruleValue.value)) / 100 : Math.max(0, ruleValue.value);
  scenarioRules.value = [...scenarioRules.value, { category: ruleCategory.value, type: ruleType.value as ScenarioRuleType, value }];
}

function applyPreset(rules: ScenarioRule[]): void {
  scenarioRules.value = rules.map((r) => ({ ...r }));
}

function removeRule(idx: number): void {
  scenarioRules.value = scenarioRules.value.filter((_, i) => i !== idx);
}

function saveScenario(): void {
  const name = scenarioName.value.trim();
  if (!name || scenarioRules.value.length === 0) return;
  const replaced = saved.value.some((s) => s.name === name);
  saved.value = [...saved.value.filter((s) => s.name !== name), { name, rules: scenarioRules.value.map((r) => ({ ...r })) }];
  debugLog("INFO", "metrics", "scenario_saved", {
    rule_count: scenarioRules.value.length,
    replaced,
    saved_count: saved.value.length,
  });
  scenarioName.value = "";
}

function loadScenario(s: SavedScenario): void {
  scenarioRules.value = s.rules.map((r) => ({ ...r }));
}
</script>

<template>
  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Preset scenario cards</div>
    <div class="preset-grid">
      <button v-for="p in report.scenarios.presets" :key="p.name" type="button" class="preset-card" @click="applyPreset(p.rules)">
        <strong>{{ p.name }}</strong>
        <span>{{ p.description }}</span>
        <em>{{ money(p.impact.savings) }} savings</em>
      </button>
    </div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Scenario builder</div>
    <div class="scenario-split q-mb-sm">
      <div><span>Baseline annual</span><strong>{{ money(scenarioImpact.baselineAnnual) }}</strong></div>
      <div><span>Scenario annual</span><strong>{{ money(scenarioImpact.scenarioAnnual) }}</strong></div>
      <div><span>Annual savings</span><strong class="text-positive">{{ money(scenarioImpact.savings) }}</strong></div>
    </div>
    <div class="chip-row q-mb-sm">
      <q-chip v-for="(r, i) in scenarioRules" :key="`${r.category}-${i}`" removable color="primary" text-color="white" @remove="removeRule(i)">{{ ruleText(r) }}</q-chip>
      <span v-if="scenarioRules.length === 0" class="text-caption text-grey-6">Apply a preset or add rules below.</span>
    </div>
    <div class="row q-col-gutter-sm">
      <div class="col-12 col-sm-4">
        <ChipPicker
          v-model="ruleCategoryModel"
          :options="scenarioCategoryOptions"
          label="Category"
          placeholder="Search categories..."
          :clearable="false"
          class="scenario-cat-picker"
        />
      </div>
      <SelectSheet v-model="ruleType" class="col-12 col-sm-4" :options="ruleTypeOptions" label="Rule" dense />
      <q-input v-model.number="ruleValue" class="col-8 col-sm-3" type="number" dense outlined :label="ruleType === 'multiplier' ? 'Percent' : ruleType === 'cap-monthly' ? 'Amount' : 'Months'" />
      <div class="col-4 col-sm-1"><q-btn color="primary" dense label="Add" class="full-width" @click="addRule" /></div>
    </div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Scenario comparison bars</div>
    <div class="chart-box"><Bar :data="scenarioComparisonData" :options="horizontalBarOptions" /></div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Cumulative savings over time</div>
    <div class="chart-box"><Line :data="scenarioCumulativeData" :options="projectionLineOptions" /></div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Long-term impact projection</div>
    <div class="chart-box chart-sm"><Bar :data="compoundData" :options="barOptions" /></div>
    <div class="tile-sub q-mt-xs">Assumes annual savings are invested at 6% per year.</div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Goal timeline</div>
    <div class="row q-col-gutter-sm">
      <q-input v-model="goalAmount" class="col" type="number" dense outlined label="Savings goal" prefix="₱" />
      <q-input v-model="currentMonthlySavings" class="col" type="number" dense outlined label="Current monthly saving" prefix="₱" />
    </div>
    <div v-if="goalTimeline" class="tile-sub q-mt-sm">
      Baseline: {{ goalTimeline.baselineMonths }} months. Scenario: {{ goalTimeline.scenarioMonths }} months.
      <strong>{{ goalTimeline.baselineMonths - goalTimeline.scenarioMonths }} months sooner.</strong>
    </div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Reverse solver</div>
    <q-input v-model="targetSavings" type="number" dense outlined label="I want to save per year" prefix="₱" />
    <div v-if="reverseSolver.rules.length" class="q-mt-sm">
      <div v-for="r in reverseSolver.rules" :key="`${r.category}-${r.value}`" class="rank-line"><span>{{ ruleText(r) }}</span><strong>{{ money((1 - r.value) * (report.scenarios.categories.find((c) => c.category === r.category)?.baselineAnnual ?? 0)) }}</strong></div>
      <q-btn dense no-caps color="primary" label="Apply proposal" class="q-mt-sm" @click="scenarioRules = reverseSolver.rules" />
    </div>
  </div>

  <div class="card q-pa-md q-mb-sm">
    <div class="metric-label q-mb-sm">Save scenarios</div>
    <div class="row q-col-gutter-sm">
      <q-input v-model="scenarioName" class="col" dense outlined label="Scenario name" />
      <div class="col-auto"><q-btn color="primary" dense no-caps label="Save" @click="saveScenario" /></div>
    </div>
    <div v-if="saved.length" class="q-mt-sm">
      <q-chip v-for="s in saved" :key="s.name" clickable @click="loadScenario(s)">{{ s.name }}</q-chip>
    </div>
  </div>
</template>

<style scoped>
.chart-box {
  position: relative;
  height: 240px;
}
.chart-sm {
  height: 180px;
}
.tile-sub {
  color: var(--ios-muted);
  font-size: 0.78rem;
}
.rank-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 0;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
  font-size: 13px;
}
.rank-line:first-of-type {
  border-top: none;
}
.preset-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 8px;
}
.preset-card {
  border: 1px solid rgba(0, 0, 0, 0.08);
  border-radius: 12px;
  background: #fff;
  text-align: left;
  padding: 10px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-height: 112px;
}
.preset-card span {
  color: var(--ios-muted);
  font-size: 12px;
  flex: 1;
}
.preset-card em {
  color: #1e8e3e;
  font-style: normal;
  font-weight: 700;
  font-size: 12px;
}
.scenario-split {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}
.chip-row {
  min-height: 32px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}
@media (max-width: 520px) {
  .scenario-split {
    grid-template-columns: 1fr;
  }
}
</style>
