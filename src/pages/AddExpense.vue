<script setup lang="ts">
import { ref, onMounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useQuasar } from "quasar";
import { api, type Tag, type NewExpense } from "../lib/api";
import { pesoToMinor, minorToInput } from "../lib/money";
import { advancedMode } from "../lib/settings";

const route = useRoute();
const router = useRouter();
const $q = useQuasar();

const editId = ref<number | null>(null);
const amount = ref("");
const description = ref("");
const merchant = ref("");
const notes = ref("");
const recurring = ref(false);
const dateStr = ref(localDateInput(new Date()));
const allTags = ref<Tag[]>([]);
const selectedTags = ref<number[]>([]);
const saving = ref(false);

function localDateInput(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(
    d.getDate()
  ).padStart(2, "0")}`;
}

function isSelected(id: number): boolean {
  return selectedTags.value.includes(id);
}
function toggleTag(id: number): void {
  selectedTags.value = isSelected(id)
    ? selectedTags.value.filter((x) => x !== id)
    : [...selectedTags.value, id];
}

// Combine the chosen date with the current time, capped at "now" so the domain
// rule "no future timestamps" is never violated.
function buildSpentAt(): string {
  const now = new Date();
  const [y, m, d] = dateStr.value.split("-").map(Number);
  const dt = new Date(y, m - 1, d, now.getHours(), now.getMinutes(), now.getSeconds());
  return (dt.getTime() > now.getTime() ? now : dt).toISOString();
}

async function save(): Promise<void> {
  const amountMinor = pesoToMinor(amount.value);
  if (amountMinor <= 0) {
    $q.notify({ type: "negative", message: "Enter an amount greater than zero" });
    return;
  }
  const payload: NewExpense = {
    amount_minor: amountMinor,
    description: description.value.trim(),
    merchant: merchant.value.trim() || null,
    notes: notes.value.trim(),
    recurring: recurring.value,
    spent_at: buildSpentAt(),
    tag_ids: selectedTags.value,
  };
  saving.value = true;
  try {
    if (editId.value !== null) {
      await api.updateExpense(editId.value, payload);
      $q.notify({ type: "positive", message: "Expense updated" });
    } else {
      await api.createExpense(payload);
      $q.notify({ type: "positive", message: "Expense saved" });
    }
    router.push("/history");
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  } finally {
    saving.value = false;
  }
}

onMounted(async () => {
  try {
    allTags.value = await api.listTags();
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  }

  const idParam = route.params.id;
  if (typeof idParam === "string") {
    editId.value = Number(idParam);
    try {
      const e = await api.getExpense(editId.value);
      amount.value = minorToInput(e.amount_minor, e.currency_exponent);
      description.value = e.description;
      merchant.value = e.merchant ?? "";
      notes.value = e.notes;
      recurring.value = e.recurring;
      dateStr.value = localDateInput(new Date(e.spent_at));
      selectedTags.value = e.tags.map((t) => t.id);
    } catch (err) {
      $q.notify({ type: "negative", message: String(err) });
    }
  }
});
</script>

<template>
  <q-page class="q-pa-md">
    <div class="text-h5 q-mb-md">
      {{ editId === null ? "Add Expense" : "Edit Expense" }}
    </div>

    <div class="card q-pa-md q-mb-md">
      <div class="metric-label q-mb-xs">Amount</div>
      <q-input
        v-model="amount"
        prefix="₱"
        type="text"
        inputmode="decimal"
        placeholder="0.00"
        borderless
        autofocus
        class="amount-input"
      />
    </div>

    <div class="card q-pa-md q-mb-md">
      <q-input v-model="description" label="Description" outlined dense />
      <q-input
        v-model="dateStr"
        type="date"
        label="Date"
        outlined
        dense
        class="q-mt-md"
      />
    </div>

    <div class="card q-pa-md q-mb-md">
      <div class="metric-label q-mb-sm">Tags</div>
      <div class="row q-gutter-xs">
        <q-chip
          v-for="t in allTags"
          :key="t.id"
          clickable
          dense
          :outline="!isSelected(t.id)"
          :style="
            isSelected(t.id)
              ? { backgroundColor: t.color, color: '#fff' }
              : { color: t.color, borderColor: t.color }
          "
          :label="t.name"
          @click="toggleTag(t.id)"
        />
      </div>
    </div>

    <div v-if="advancedMode" class="card q-pa-md q-mb-md">
      <div class="metric-label q-mb-sm">Advanced</div>
      <q-input v-model="merchant" label="Merchant" outlined dense />
      <q-input
        v-model="notes"
        label="Notes"
        type="textarea"
        autogrow
        outlined
        dense
        class="q-mt-md"
      />
      <q-toggle v-model="recurring" label="Recurring" class="q-mt-sm" />
    </div>

    <q-btn
      :loading="saving"
      :label="editId === null ? 'Save Expense' : 'Update Expense'"
      color="primary"
      class="full-width"
      size="lg"
      unelevated
      rounded
      @click="save"
    />
  </q-page>
</template>

<style scoped>
.amount-input :deep(input) {
  font-size: 2rem;
  font-weight: 700;
}
</style>
