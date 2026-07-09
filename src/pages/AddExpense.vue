<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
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
const dateDisplay = computed(() => {
  const [y, m, d] = dateStr.value.split("-").map(Number);
  return new Date(y, m - 1, d).toLocaleDateString(undefined, {
    weekday: "short",
    month: "short",
    day: "numeric",
    year: "numeric",
  });
});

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
  const editingId = editId.value;
  const isEditing = editingId !== null;
  const payload: NewExpense = {
    amount_minor: amountMinor,
    notes: note.value.trim(),
    spent_at: buildSpentAt(),
    tag_ids: selectedTags.value,
  };
  saving.value = true;
  try {
    if (isEditing) {
      await api.updateExpense(editingId, payload);
      notify($q,{ type: "positive", message: "Expense updated" });
    } else {
      await api.createExpense(payload);
      notify($q,{ type: "positive", message: "Expense saved" });
    }
    invalidate();
    if (isEditing && route.query.returnTo === "history" && window.history.length > 1) router.back();
    else router.push("/history");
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
    <div class="form-head q-mb-md">
      <q-btn
        flat
        round
        dense
        icon="arrow_back"
        aria-label="Back"
        class="q-mr-sm"
        @click="goBack"
      />
      <div class="text-h5 form-title">
        {{ editId === null ? "Add Expense" : "Edit Expense" }}
      </div>
      <q-space />
      <q-btn
        flat
        round
        dense
        color="primary"
        icon="check"
        :loading="saving"
        :disable="saving"
        :aria-label="editId === null ? 'Save expense' : 'Update expense'"
        @click="save"
      />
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
        class="amount-input"
      />
    </div>

    <div class="card q-pa-md q-mb-md">
      <div class="row q-col-gutter-sm">
        <q-input :model-value="dateDisplay" label="Date" readonly outlined dense class="col">
          <template #prepend><q-icon name="event" /></template>
          <q-menu anchor="bottom left" self="top left">
            <q-date v-model="dateStr" mask="YYYY-MM-DD" today-btn minimal>
              <div class="row justify-end">
                <q-btn v-close-popup label="Done" flat color="primary" dense />
              </div>
            </q-date>
          </q-menu>
        </q-input>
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
  </q-page>
</template>

<style scoped>
.form-head {
  position: sticky;
  top: calc(env(safe-area-inset-top) + 8px);
  z-index: 5;
  display: flex;
  align-items: center;
  gap: 4px;
  margin: -8px -8px 16px;
  padding: 8px;
  border-radius: 0 0 14px 14px;
  background: rgba(242, 242, 247, 0.94);
  backdrop-filter: blur(12px);
}
.form-title {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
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
