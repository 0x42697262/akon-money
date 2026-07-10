<script setup lang="ts">
// One ranked list row: color dot + name, an optional middle figure (count or
// share), the amount, and an optional drill-in chevron. Emits click when
// tappable.
defineProps<{
  color: string;
  name: string;
  value: string;
  mid?: string;
  chevron?: boolean;
  selected?: boolean;
  transfer?: boolean;
  tappable?: boolean;
}>();
defineEmits<{ (e: "click"): void }>();
</script>

<template>
  <div
    class="rank-row"
    :class="{ tappable, 'sel-row': selected }"
    :role="tappable ? 'button' : undefined"
    @click="tappable && $emit('click')"
  >
    <span class="rank-name">
      <span class="dot" :style="{ background: color }"></span>{{ name }}
      <q-icon v-if="transfer" name="swap_horiz" size="14px" class="xfer" />
    </span>
    <span v-if="mid !== undefined" class="rank-mid">{{ mid }}</span>
    <span class="rank-val">{{ value }}</span>
    <q-icon v-if="chevron" name="chevron_right" size="16px" class="row-chevron" />
  </div>
</template>

<style scoped>
.rank-row {
  display: flex;
  align-items: center;
  padding: 6px 0;
  font-size: 13px;
  border-top: 1px solid rgba(0, 0, 0, 0.05);
}
.rank-row:first-of-type {
  border-top: none;
}
.tappable {
  cursor: pointer;
}
.sel-row {
  background: rgba(43, 111, 240, 0.08);
  border-radius: 6px;
  font-weight: 600;
}
.sel-row .rank-name {
  font-weight: 600;
}
.rank-name {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #1c1c1e;
}
.rank-mid {
  color: #8e8e93;
  flex: 0 0 auto;
  margin-left: auto;
  margin-right: 16px;
  font-variant-numeric: tabular-nums;
}
.rank-val {
  flex: 0 0 auto;
  padding-left: 8px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.row-chevron {
  color: #8e8e93;
  flex: none;
  margin-left: 6px;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
}
.xfer {
  color: #5856d6;
  flex: none;
}
</style>
