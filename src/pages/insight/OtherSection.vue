<script setup lang="ts">
// Every category/tag behind the donut's "Other" slice, each drillable.
import { computed } from "vue";
import type { AnalyticsReport, CategoryTotal } from "../../lib/analytics";
import { money, pct } from "../../lib/format";
import RankRow from "../../components/RankRow.vue";

const props = defineProps<{ report: AnalyticsReport; dim: "tag" | "category" }>();
const emit = defineEmits<{ (e: "drill", kind: string, extra: Record<string, string>): void }>();

const otherSeries = computed<CategoryTotal[]>(() =>
  props.dim === "category" ? props.report.superCategories : props.report.categories
);
const otherGrand = computed(() => otherSeries.value.reduce((s, r) => s + r.total, 0));
</script>

<template>
  <div v-if="otherSeries.length === 0" class="card q-pa-lg text-center text-grey-6">
    No spending in this range.
  </div>
  <div v-else class="card q-pa-md q-mb-md">
    <RankRow
      v-for="r in otherSeries"
      :key="r.name"
      :color="r.color"
      :name="r.name"
      :mid="otherGrand ? pct((r.total / otherGrand) * 100, 0) : '0%'"
      :value="money(r.total)"
      chevron
      tappable
      @click="emit('drill', dim === 'category' ? 'super' : 'category', { name: r.name })"
    />
  </div>
</template>
