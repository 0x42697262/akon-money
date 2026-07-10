<script setup lang="ts">
// A card with a row of small labeled stats ("Total / Txns / Avg / Share").
defineProps<{ stats: { label: string; value: string }[] }>();
</script>

<template>
  <div class="card q-pa-md q-mb-sm stat-row">
    <div v-for="s in stats" :key="s.label" class="stat-cell">
      <div class="metric-label">{{ s.label }}</div>
      <div class="stat-value ellipsis">{{ s.value }}</div>
    </div>
  </div>
</template>

<style scoped>
.stat-row {
  display: flex;
  justify-content: space-between;
  gap: 4px;
}
.stat-cell {
  flex: 1;
  text-align: center;
  min-width: 0;
}
.stat-value {
  font-size: 0.9rem;
  font-weight: 700;
}
</style>
