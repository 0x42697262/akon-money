<script setup lang="ts">
import { ref, onMounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useQuasar } from "quasar";
import { api, type NewExpense } from "../lib/api";
import { pesoToMinor, minorToInput } from "../lib/money";
import { showTransactionIds } from "../lib/settings";
import TagPicker from "../components/TagPicker.vue";
import { notify } from "../lib/notify";
import { invalidate } from "../lib/expenses-store";

const route = useRoute();
const router = useRouter();
const $q = useQuasar();

const editId = ref<number | null>(null);
const amount = ref("");
const note = ref("");
const dateStr = ref(localDateInput(new Date()));
const timeStr = ref(localTimeInput(new Date()));
const selectedTags = ref<number[]>([]);
const saving = ref(false);

function localDateInput(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(
    d.getDate()
  ).padStart(2, "0")}`;
}
function localTimeInput(d: Date): string {
  return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
}

// Combine the chosen date + time (24h), capped at "now" so the domain rule
// "no future timestamps" is never violated. Missing time falls back to now's.
function buildSpentAt(): string {
  const now = new Date();
  const [y, m, d] = dateStr.value.split("-").map(Number);
  const [hh, mm] = (timeStr.value || localTimeInput(now)).split(":").map(Number);
  const dt = new Date(y, m - 1, d, hh, mm, 0);
  return (dt.getTime() > now.getTime() ? now : dt).toISOString();
}

function goBack(): void {
  if (window.history.length > 1) router.back();
  else router.push("/history");
}

async function save(): Promise<void> {
  const amountMinor = pesoToMinor(amount.value);
  if (amountMinor <= 0) {
    notify($q,{ type: "negative", message: "Enter an amount greater than zero" });
    return;
  }
  const payload: NewExpense = {
    amount_minor: amountMinor,
    notes: note.value.trim(),
    spent_at: buildSpentAt(),
    tag_ids: selectedTags.value,
  };
  saving.value = true;
  try {
    if (editId.value !== null) {
      await api.updateExpense(editId.value, payload);
      notify($q,{ type: "positive", message: "Expense updated" });
    } else {
      await api.createExpense(payload);
      notify($q,{ type: "positive", message: "Expense saved" });
    }
    invalidate();
    router.push("/history");
  } catch (e) {
    notify($q,{ type: "negative", message: String(e) });
  } finally {
    saving.value = false;
  }
}

onMounted(async () => {
  const idParam = route.params.id;
  if (typeof idParam === "string") {
    editId.value = Number(idParam);
    try {
      const e = await api.getExpense(editId.value);
      amount.value = minorToInput(e.amount_minor, e.currency_exponent);
      note.value = e.notes;
      dateStr.value = localDateInput(new Date(e.spent_at));
      timeStr.value = localTimeInput(new Date(e.spent_at));
      selectedTags.value = e.tags.map((t) => t.id);
    } catch (err) {
      notify($q,{ type: "negative", message: String(err) });
    }
  }
});
</script>

<template>
  <q-page class="q-pa-md">
    <div class="row items-center q-mb-md">
      <q-btn
        flat
        round
        dense
        icon="arrow_back"
        aria-label="Back"
        class="q-mr-sm"
        @click="goBack"
      />
      <div class="text-h5">
        {{ editId === null ? "Add Expense" : "Edit Expense" }}
      </div>
    </div>

    <div v-if="showTransactionIds" class="transaction-id q-mb-md">
      Transaction ID: {{ editId === null ? "Not assigned yet" : editId }}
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
      <div class="row q-col-gutter-sm">
        <q-input v-model="dateStr" type="date" label="Date" outlined dense class="col" />
        <q-input v-model="timeStr" type="time" label="Time" outlined dense class="col" />
      </div>
    </div>

    <div class="card q-pa-md q-mb-md">
      <div class="metric-label q-mb-sm">Tags</div>
      <TagPicker v-model="selectedTags" />
    </div>

    <div class="card q-pa-md q-mb-md">
      <q-input v-model="note" label="Note" type="textarea" autogrow outlined dense />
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
.transaction-id {
  color: #8e8e93;
  font-size: 12px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}
</style>
