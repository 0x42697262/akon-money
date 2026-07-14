<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useQuasar } from "quasar";
import { storeToRefs } from "pinia";
import { api, type NewExpense } from "../lib/api";
import { pesoToMinor, minorToInput } from "../lib/format";
import TagPicker from "../components/TagPicker.vue";
import BottomSheet from "../components/BottomSheet.vue";
import { notify } from "../lib/notify";
import { errorMessage } from "../lib/errors";
import { debugLog } from "../lib/debug-log";
import { useExpensesStore } from "../stores/expenses";
import { useSettingsStore } from "../stores/settings";

const route = useRoute();
const router = useRouter();
const $q = useQuasar();
const { invalidate } = useExpensesStore();
const { showTransactionIds } = storeToRefs(useSettingsStore());

const editId = ref<number | null>(null);
const amount = ref("");
const note = ref("");
const dateStr = ref(localDateInput(new Date()));
const timeStr = ref(localTimeInput(new Date()));
const dateSheet = ref(false);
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
    debugLog("WARN", "validation", "expense_form_rejected", {
      reason: "amount_nonpositive",
      editing: editId.value !== null,
    });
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
    notify($q,{ type: "negative", message: errorMessage(e) });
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
      notify($q,{ type: "negative", message: errorMessage(err) });
    }
  }
});
</script>

<template>
  <q-page class="q-pa-md">
    <div class="form-header row items-center q-mb-md">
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
        unelevated
        rounded
        no-caps
        color="primary"
        :label="editId === null ? 'Save' : 'Update'"
        :loading="saving"
        :disable="saving"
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
        <q-input
          :model-value="dateDisplay"
          label="Date"
          readonly
          outlined
          dense
          class="col date-field"
          @click="dateSheet = true"
        >
          <template #prepend><q-icon name="event" /></template>
        </q-input>
        <BottomSheet v-model="dateSheet" title="Select date">
          <div class="date-sheet">
            <q-date v-model="dateStr" mask="YYYY-MM-DD" today-btn minimal class="date-cal" />
            <div class="row justify-end q-mt-sm q-px-sm">
              <q-btn unelevated no-caps color="primary" label="Done" @click="dateSheet = false" />
            </div>
          </div>
        </BottomSheet>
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
.form-header {
  position: sticky;
  top: env(safe-area-inset-top);
  z-index: 20;
  margin-right: -16px;
  margin-left: -16px;
  padding: 8px 16px;
  background: rgba(242, 242, 247, 0.94);
  border-bottom: 1px solid rgba(0, 0, 0, 0.06);
  box-shadow: 0 4px 12px rgba(28, 28, 30, 0.05);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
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
.date-field {
  cursor: pointer;
}
.date-sheet {
  display: flex;
  flex-direction: column;
  align-items: center;
}
.date-cal {
  box-shadow: none;
  width: 100%;
  max-width: 340px;
}
</style>
