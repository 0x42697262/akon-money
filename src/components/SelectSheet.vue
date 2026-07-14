<script setup lang="ts" generic="T extends string | number">
// A dropdown-style single select that opens as a modal bottom sheet instead of a
// desktop-style popup menu. Drop-in for the app's single q-selects: same
// { label, value } options and emit-value semantics, same outlined/dense field
// look, but the options list slides up from the bottom.
import { computed, ref } from "vue";
import BottomSheet from "./BottomSheet.vue";

interface SheetOption {
  label: string;
  value: T;
}

const props = withDefaults(
  defineProps<{
    modelValue: T;
    options: SheetOption[];
    label?: string;
    dense?: boolean;
    placeholder?: string;
  }>(),
  { label: "", dense: false, placeholder: "" }
);
const emit = defineEmits<{ (e: "update:modelValue", v: T): void }>();

const open = ref(false);
const selectedLabel = computed(
  () => props.options.find((o) => o.value === props.modelValue)?.label ?? ""
);

function choose(v: T): void {
  emit("update:modelValue", v);
  open.value = false;
}
</script>

<template>
  <!-- The click lives on the wrapper so the WHOLE field — text, label, and the
       chevron in the append slot — opens the sheet (an @click on q-input itself
       doesn't fire for taps on the append icon). The input is readonly display
       only; the value is committed by `choose` from the sheet. -->
  <div class="select-sheet-root" @click="open = true">
    <q-input
      :model-value="selectedLabel"
      :label="label"
      :placeholder="placeholder"
      readonly
      outlined
      :dense="dense"
      class="select-sheet"
    >
      <template #append><q-icon name="expand_more" /></template>
    </q-input>

    <BottomSheet v-model="open" :title="label">
      <q-list>
        <q-item
          v-for="o in options"
          :key="String(o.value)"
          clickable
          :active="o.value === modelValue"
          active-class="select-sheet-active"
          @click="choose(o.value)"
        >
          <q-item-section>{{ o.label }}</q-item-section>
          <q-item-section v-if="o.value === modelValue" side>
            <q-icon name="check" color="primary" />
          </q-item-section>
        </q-item>
      </q-list>
    </BottomSheet>
  </div>
</template>

<style scoped>
.select-sheet {
  cursor: pointer;
}
.select-sheet-active {
  color: var(--q-primary);
  font-weight: 600;
}
</style>
