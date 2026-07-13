<script setup lang="ts">
// Compare N user-picked tags side by side: per-tag total / avg-per-txn / txn
// count / share, plus a monthly-trend line per tag. Operates on the range-clipped
// records (all of them, not just true-spending) so transfer tags can be compared
// too; each tag carries the FULL amount of every expense it's on (exposure), so
// shares can collectively exceed 100%.
import { computed, onMounted, ref } from "vue";
import { Line } from "vue-chartjs";
import type { ChartData } from "chart.js";
import { compareTags } from "../../lib/analytics";
import { api, type ExpenseRecord, type Tag } from "../../lib/api";
import { money, monthShort, pct } from "../../lib/format";
import { projectionLineOptions } from "../../lib/chart-options";
import TagPicker from "../../components/TagPicker.vue";
import "../../lib/charts";

const props = defineProps<{ clipped: ExpenseRecord[] }>();
const selected = defineModel<number[]>("tags", { required: true });

// Loaded so a picked tag with no transactions in range still shows (name/color).
const allTags = ref<Tag[]>([]);
onMounted(async () => {
  try {
    allTags.value = await api.listTags();
  } catch {
    /* non-fatal */
  }
});
const byId = computed(() => new Map(allTags.value.map((t) => [t.id, t])));

const compareInput = computed(() =>
  selected.value
    .map((id) => byId.value.get(id))
    .filter((t): t is Tag => !!t)
    .map((t) => ({ id: t.id, name: t.name, color: t.color }))
);
const comparison = computed(() => compareTags(props.clipped, compareInput.value));
const hasSeries = computed(() => comparison.value.months.length >= 2 && comparison.value.rows.length > 0);

const chartData = computed<ChartData<"line">>(() => ({
  labels: comparison.value.months.map(monthShort),
  datasets: comparison.value.rows.map((r) => ({
    label: r.name,
    data: r.values,
    borderColor: r.color,
    backgroundColor: r.color,
    tension: 0.3,
    pointRadius: 2,
    borderWidth: 2,
  })),
}));
</script>

<template>
  <TagPicker v-model="selected" />

  <div v-if="comparison.rows.length === 0" class="card q-pa-lg text-center text-grey-6 q-mt-sm">
    Pick two or more tags above to compare them.
  </div>

  <template v-else>
    <div class="card q-pa-md q-mb-sm cmp-table-wrap q-mt-sm">
      <table class="cmp-table">
        <thead>
          <tr>
            <th class="cmp-name">Tag</th>
            <th>Total</th>
            <th>Avg/txn</th>
            <th>Txns</th>
            <th>Share</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="r in comparison.rows" :key="r.id">
            <td class="cmp-name">
              <span class="cmp-dot" :style="{ backgroundColor: r.color }" />{{ r.name }}
            </td>
            <td>{{ money(r.total) }}</td>
            <td>{{ money(r.avg) }}</td>
            <td>{{ r.count }}</td>
            <td>{{ pct(r.share, 0) }}</td>
          </tr>
        </tbody>
      </table>
      <div class="text-caption text-grey-6 q-mt-sm">
        Each tag counts the full amount of every expense it's on, so shares can add up past 100%.
      </div>
    </div>

    <div v-if="hasSeries" class="card q-pa-md q-mb-sm">
      <div class="metric-label q-mb-sm">Monthly trend</div>
      <div class="cmp-chart"><Line :data="chartData" :options="projectionLineOptions" /></div>
    </div>
  </template>
</template>

<style scoped>
.cmp-table-wrap {
  overflow-x: auto;
}
.cmp-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.cmp-table th,
.cmp-table td {
  padding: 7px 10px;
  text-align: right;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.cmp-table th {
  font-size: 11px;
  font-weight: 600;
  color: #8e8e93;
  text-transform: uppercase;
  letter-spacing: 0.4px;
  border-bottom: 1px solid rgba(0, 0, 0, 0.08);
}
.cmp-table td {
  border-bottom: 1px solid rgba(0, 0, 0, 0.05);
}
.cmp-table tr:last-child td {
  border-bottom: none;
}
.cmp-name {
  text-align: left;
}
.cmp-dot {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  margin-right: 7px;
  vertical-align: middle;
}
.cmp-chart {
  position: relative;
  height: 240px;
}
</style>
