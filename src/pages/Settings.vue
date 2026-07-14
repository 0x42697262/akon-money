<script setup lang="ts">
import { computed, ref, onMounted } from "vue";
import { useQuasar } from "quasar";
import { save, open } from "@tauri-apps/plugin-dialog";
import { readFile } from "@tauri-apps/plugin-fs";
import { getVersion } from "@tauri-apps/api/app";
import {
  api,
  type CsvColumnConfig,
  type DbStats,
  type LogInfo,
} from "../lib/api";
import { storeToRefs } from "pinia";
import { formatBytes } from "../lib/format";
import { notify } from "../lib/notify";
import { errorMessage } from "../lib/errors";
import { debugErrorKind, debugLog } from "../lib/debug-log";
import { useExpensesStore } from "../stores/expenses";
import { useSettingsStore } from "../stores/settings";
import DebugLogViewer from "../components/DebugLogViewer.vue";

interface CsvColumnDraft extends CsvColumnConfig {
  enabled: boolean;
  defaultHeader: string;
}

const $q = useQuasar();
const { invalidate } = useExpensesStore();
const { modifiableTagIds, showTransactionIds } = storeToRefs(useSettingsStore());
const stats = ref<DbStats | null>(null);
const logInfo = ref<LogInfo | null>(null);
const version = ref("");
const showLog = ref(false);
const debugEnabled = ref(false);
const debugBusy = ref(false);
const showCsvOptions = ref(false);
const csvColumns = ref<CsvColumnDraft[]>([]);
const csvSizeBytes = ref<number | null>(null);
const csvSizeLoading = ref(false);
const selectedCsvColumnCount = computed(
  () => csvColumns.value.filter((c) => c.enabled).length
);
let csvSizeRequestId = 0;

async function loadStats(): Promise<void> {
  try {
    stats.value = await api.dbStats();
  } catch (e) {
    notify($q,{ type: "negative", message: errorMessage(e) });
  }
}

async function loadLog(): Promise<void> {
  try {
    const info = await api.logInfo();
    logInfo.value = info;
    debugEnabled.value = info.enabled;
  } catch {
    /* non-fatal */
  }
}

async function toggleDebugLogging(value: boolean): Promise<void> {
  debugBusy.value = true;
  try {
    await api.setDebugLogging(value);
    await loadLog();
    notify($q, {
      type: "positive",
      message: value ? "Debug logging enabled" : "Debug logging disabled",
    });
  } catch (e) {
    debugEnabled.value = !value; // revert the toggle
    notify($q, { type: "negative", message: errorMessage(e) });
  } finally {
    debugBusy.value = false;
  }
}

function viewLog(): void {
  showLog.value = true;
}

async function exportLog(): Promise<void> {
  const dest = await save({
    defaultPath: "akon-money-debug.log",
    filters: [{ name: "Log", extensions: ["log", "txt"] }],
  });
  debugLog("DEBUG", "file", "file_dialog_completed", {
    operation: "log_export",
    outcome: dest ? "selected" : "cancelled",
  });
  if (!dest) return;
  try {
    await api.exportLog(dest);
    notify($q,{ type: "positive", message: "Debug log exported" });
  } catch (e) {
    notify($q,{ type: "negative", message: errorMessage(e) });
  }
}

async function exportDb(): Promise<void> {
  const dest = await save({
    defaultPath: "akon-money-backup.db",
    filters: [{ name: "SQLite", extensions: ["db"] }],
  });
  debugLog("DEBUG", "file", "file_dialog_completed", {
    operation: "db_export",
    outcome: dest ? "selected" : "cancelled",
  });
  if (!dest) return;
  try {
    await api.exportDb(dest);
    notify($q,{ type: "positive", message: "Database exported" });
  } catch (e) {
    notify($q,{ type: "negative", message: errorMessage(e) });
  }
}

function selectedCsvColumns(): CsvColumnConfig[] {
  return csvColumns.value
    .filter((column) => column.enabled)
    .map((column) => ({
      key: column.key,
      header: column.header.trim() || column.defaultHeader,
      tags_as_ids: column.tags_as_ids,
      amount_minor_divided: column.amount_minor_divided,
      spent_at_date_only: column.spent_at_date_only,
    }));
}

// Reorder columns with up/down buttons instead of drag-and-drop: HTML5 DnD is
// unreliable under touch on the Android WebView, so this is smoother and always
// works. Column order doesn't change the file's byte size, so no size refresh.
function moveCsvColumn(index: number, dir: -1 | 1): void {
  const target = index + dir;
  if (target < 0 || target >= csvColumns.value.length) return;
  const columns = [...csvColumns.value];
  const [moved] = columns.splice(index, 1);
  if (!moved) return;
  columns.splice(target, 0, moved);
  csvColumns.value = columns;
}

async function refreshCsvSize(): Promise<void> {
  const requestId = ++csvSizeRequestId;
  const columns = selectedCsvColumns();
  if (columns.length === 0) {
    csvSizeBytes.value = 0;
    csvSizeLoading.value = false;
    return;
  }

  csvSizeLoading.value = true;
  try {
    const size = await api.exportCsvSize(columns);
    if (requestId === csvSizeRequestId) csvSizeBytes.value = size;
  } catch {
    if (requestId === csvSizeRequestId) csvSizeBytes.value = null;
  } finally {
    if (requestId === csvSizeRequestId) csvSizeLoading.value = false;
  }
}

async function exportCsv(): Promise<void> {
  try {
    const columns = await api.csvExportColumns();
    csvColumns.value = columns.map((column) => ({
      ...column,
      tags_as_ids: column.tags_as_ids ?? false,
      amount_minor_divided: column.amount_minor_divided ?? false,
      spent_at_date_only: column.spent_at_date_only ?? false,
      enabled: true,
      defaultHeader: column.header,
    }));
    showCsvOptions.value = true;
    await refreshCsvSize();
  } catch (e) {
    notify($q,{ type: "negative", message: errorMessage(e) });
  }
}

async function confirmCsvExport(): Promise<void> {
  const columns = selectedCsvColumns();
  if (columns.length === 0) {
    debugLog("WARN", "validation", "csv_export_rejected", { reason: "no_columns" });
    notify($q,{ type: "negative", message: "Select at least one CSV column" });
    return;
  }

  const dest = await save({
    defaultPath: "expenses.csv",
    filters: [{ name: "CSV", extensions: ["csv"] }],
  });
  debugLog("DEBUG", "file", "file_dialog_completed", {
    operation: "csv_export",
    outcome: dest ? "selected" : "cancelled",
  });
  if (!dest) return;
  try {
    await api.exportCsv(dest, columns);
    showCsvOptions.value = false;
    const size =
      csvSizeBytes.value == null ? "" : ` (${formatBytes(csvSizeBytes.value)})`;
    notify($q,{ type: "positive", message: `CSV exported${size}` });
  } catch (e) {
    notify($q,{ type: "negative", message: errorMessage(e) });
  }
}

async function importCsv(): Promise<void> {
  const src = await open({
    multiple: false,
    filters: [{ name: "CSV", extensions: ["csv"] }],
  });
  const selected = typeof src === "string";
  debugLog("DEBUG", "file", "file_dialog_completed", {
    operation: "csv_import",
    outcome: selected ? "selected" : "cancelled",
  });
  if (typeof src !== "string") return;

  let bytes: number[];
  try {
    bytes = Array.from(await readFile(src));
    debugLog("DEBUG", "file", "file_read_completed", {
      operation: "csv_import",
      bytes: bytes.length,
    });
  } catch (e) {
    debugLog("ERROR", "file", "file_read_failed", {
      operation: "csv_import",
      error_kind: debugErrorKind(e),
    });
    notify($q,{ type: "negative", message: errorMessage(e) });
    return;
  }
  try {
    const imported = await api.importCsvBytes(bytes);
    invalidate();
    await loadStats();
    notify($q,{ type: "positive", message: `Imported ${imported} expense(s)` });
  } catch (e) {
    notify($q,{ type: "negative", message: errorMessage(e) });
  }
}

async function importDb(): Promise<void> {
  const src = await open({
    multiple: false,
    filters: [{ name: "SQLite", extensions: ["db"] }],
  });
  const selected = typeof src === "string";
  debugLog("DEBUG", "file", "file_dialog_completed", {
    operation: "db_import",
    outcome: selected ? "selected" : "cancelled",
  });
  if (typeof src !== "string") return;
  let bytes: number[];
  try {
    bytes = Array.from(await readFile(src));
    debugLog("DEBUG", "file", "file_read_completed", {
      operation: "db_import",
      bytes: bytes.length,
    });
  } catch (e) {
    debugLog("ERROR", "file", "file_read_failed", {
      operation: "db_import",
      error_kind: debugErrorKind(e),
    });
    notify($q,{ type: "negative", message: `Invalid backup: ${errorMessage(e)}` });
    return;
  }
  try {
    await api.validateImportBytes(bytes);
  } catch (e) {
    notify($q,{ type: "negative", message: `Invalid backup: ${errorMessage(e)}` });
    return;
  }
  $q.dialog({
    title: "Import database",
    message: "This replaces ALL current data with the backup. This can't be undone. Continue?",
    cancel: true,
    ok: { label: "Import", color: "negative" },
  }).onOk(async () => {
    try {
      await api.importDbBytes(bytes);
      invalidate();
      await loadStats();
      notify($q,{ type: "positive", message: "Database imported" });
    } catch (e) {
      notify($q,{ type: "negative", message: errorMessage(e) });
    }
  });
}

async function clearLog(): Promise<void> {
  $q.dialog({
    title: "Clear debug log",
    message: "Clear all debug log entries? This can't be undone.",
    cancel: true,
    ok: { label: "Clear", color: "negative" },
  }).onOk(async () => {
    try {
      await api.clearLog();
      showLog.value = false;
      await loadLog();
      notify($q,{ type: "positive", message: "Debug log cleared" });
    } catch (e) {
      notify($q,{ type: "negative", message: errorMessage(e) });
    }
  });
}

function logPreference(setting: string, enabled: boolean): void {
  debugLog("INFO", "settings", "preference_changed", { setting, enabled });
}

onMounted(async () => {
  loadStats();
  loadLog();
  try {
    version.value = await getVersion();
  } catch {
    /* not running under Tauri */
  }
});
</script>

<template>
  <q-page class="q-pa-md">
    <div class="text-h5 q-mb-md">Settings</div>

    <div class="card q-mb-md">
      <q-item-label header>Display</q-item-label>
      <q-item tag="label">
        <q-item-section>
          <q-item-label>Show transaction IDs</q-item-label>
          <q-item-label caption>Show IDs in history and expense forms</q-item-label>
        </q-item-section>
        <q-item-section side>
          <q-checkbox
            v-model="showTransactionIds"
            @update:model-value="logPreference('show_transaction_ids', Boolean($event))"
          />
        </q-item-section>
      </q-item>
      <q-item tag="label">
        <q-item-section>
          <q-item-label>Modifiable tag IDs</q-item-label>
          <q-item-label caption>Allow editing tag IDs in the Tags screen</q-item-label>
        </q-item-section>
        <q-item-section side>
          <q-checkbox
            v-model="modifiableTagIds"
            @update:model-value="logPreference('modifiable_tag_ids', Boolean($event))"
          />
        </q-item-section>
      </q-item>
    </div>

    <div class="card q-mb-md">
      <q-item-label header>Database</q-item-label>
      <q-item>
        <q-item-section>Size</q-item-section>
        <q-item-section side>{{ stats ? formatBytes(stats.size_bytes) : "…" }}</q-item-section>
      </q-item>
      <q-item>
        <q-item-section>Expenses</q-item-section>
        <q-item-section side>{{ stats?.expense_count ?? "…" }}</q-item-section>
      </q-item>
      <q-item>
        <q-item-section>Tags</q-item-section>
        <q-item-section side>{{ stats?.tag_count ?? "…" }}</q-item-section>
      </q-item>
    </div>

    <div class="card q-mb-md">
      <q-item-label header>Backup &amp; export</q-item-label>
      <q-item clickable @click="exportDb">
        <q-item-section avatar><q-icon name="save" color="primary" /></q-item-section>
        <q-item-section>Export database (.db)</q-item-section>
      </q-item>
      <q-item clickable @click="importDb">
        <q-item-section avatar><q-icon name="upload_file" color="primary" /></q-item-section>
        <q-item-section>Import database (.db)</q-item-section>
      </q-item>
      <q-item clickable @click="exportCsv">
        <q-item-section avatar><q-icon name="table_view" color="primary" /></q-item-section>
        <q-item-section>Export expenses (.csv)</q-item-section>
      </q-item>
      <q-item clickable @click="importCsv">
        <q-item-section avatar><q-icon name="playlist_add" color="primary" /></q-item-section>
        <q-item-section>Import expenses (.csv)</q-item-section>
      </q-item>
    </div>

    <div class="card q-mb-md">
      <q-item-label header>Debug log</q-item-label>
      <q-item tag="label">
        <q-item-section>
          <q-item-label>Enable debug logging</q-item-label>
          <q-item-label caption>
            Records backend calls for troubleshooting. For power users &amp; developers.
          </q-item-label>
        </q-item-section>
        <q-item-section side>
          <q-toggle
            v-model="debugEnabled"
            :disable="debugBusy"
            @update:model-value="toggleDebugLogging"
          />
        </q-item-section>
      </q-item>
      <q-item>
        <q-item-section>
          <q-item-label>Storage used</q-item-label>
          <q-item-label caption>{{ logInfo?.entries ?? "…" }} entries logged</q-item-label>
        </q-item-section>
        <q-item-section side>
          {{ logInfo ? formatBytes(logInfo.size_bytes) : "…" }}
        </q-item-section>
      </q-item>
      <q-item clickable @click="viewLog">
        <q-item-section avatar><q-icon name="visibility" color="primary" /></q-item-section>
        <q-item-section>View debug log</q-item-section>
      </q-item>
      <q-item clickable @click="exportLog">
        <q-item-section avatar><q-icon name="description" color="primary" /></q-item-section>
        <q-item-section>Export debug log</q-item-section>
      </q-item>
      <q-item clickable @click="clearLog">
        <q-item-section avatar><q-icon name="delete_sweep" color="negative" /></q-item-section>
        <q-item-section>Clear debug log</q-item-section>
      </q-item>
    </div>

    <div class="text-center text-grey-6 text-caption">
      Akon Money · v{{ version || "dev" }}
    </div>

    <q-dialog v-model="showCsvOptions">
      <q-card class="csv-card">
        <q-card-section class="row items-center q-pb-none">
          <div>
            <div class="text-h6">CSV export</div>
            <div class="text-caption text-grey-7">Choose columns and edit header names before saving.</div>
          </div>
          <q-space />
          <q-btn v-close-popup flat round dense icon="close" />
        </q-card-section>

        <q-card-section>
          <q-list bordered separator class="csv-column-list">
            <q-item
              v-for="(column, index) in csvColumns"
              :key="column.key"
            >
              <q-item-section side top>
                <q-checkbox v-model="column.enabled" @update:model-value="refreshCsvSize" />
              </q-item-section>
              <q-item-section side top>
                <div class="csv-reorder">
                  <q-btn
                    flat
                    dense
                    round
                    size="sm"
                    icon="keyboard_arrow_up"
                    :disable="index === 0"
                    aria-label="Move column up"
                    @click="moveCsvColumn(index, -1)"
                  />
                  <q-btn
                    flat
                    dense
                    round
                    size="sm"
                    icon="keyboard_arrow_down"
                    :disable="index === csvColumns.length - 1"
                    aria-label="Move column down"
                    @click="moveCsvColumn(index, 1)"
                  />
                </div>
              </q-item-section>
              <q-item-section>
                <q-input
                  v-model="column.header"
                  :disable="!column.enabled"
                  :label="column.defaultHeader"
                  dense
                  outlined
                  @update:model-value="refreshCsvSize"
                />
                <div
                  v-if="column.key === 'tags' || column.key === 'amount_minor' || column.key === 'spent_at'"
                  class="csv-column-options"
                >
                  <q-toggle
                    v-if="column.key === 'tags'"
                    v-model="column.tags_as_ids"
                    :disable="!column.enabled"
                    dense
                    label="Use tag IDs"
                    @update:model-value="refreshCsvSize"
                  />
                  <q-toggle
                    v-if="column.key === 'amount_minor'"
                    v-model="column.amount_minor_divided"
                    :disable="!column.enabled"
                    dense
                    label="Divide by exponent"
                    @update:model-value="refreshCsvSize"
                  />
                  <q-toggle
                    v-if="column.key === 'spent_at'"
                    v-model="column.spent_at_date_only"
                    :disable="!column.enabled"
                    dense
                    label="Use YYYY/MM/DD"
                    @update:model-value="refreshCsvSize"
                  />
                </div>
              </q-item-section>
            </q-item>
          </q-list>
        </q-card-section>

        <q-card-section class="row items-center q-pt-none">
          <div>
            <div class="text-subtitle2">Export file size</div>
            <div class="text-caption text-grey-7">
              {{ selectedCsvColumnCount }} column{{ selectedCsvColumnCount === 1 ? "" : "s" }} selected
            </div>
          </div>
          <q-space />
          <q-spinner v-if="csvSizeLoading" color="primary" size="20px" />
          <div v-else class="text-weight-medium">
            {{ csvSizeBytes == null ? "Unavailable" : formatBytes(csvSizeBytes) }}
          </div>
        </q-card-section>

        <q-card-actions align="right">
          <q-btn v-close-popup flat label="Cancel" />
          <q-btn
            color="primary"
            label="Export CSV"
            :disable="selectedCsvColumnCount === 0"
            @click="confirmCsvExport"
          />
        </q-card-actions>
      </q-card>
    </q-dialog>

    <DebugLogViewer v-model="showLog" />
  </q-page>
</template>

<style scoped>
.csv-card {
  width: 100%;
  max-width: 640px;
}
.csv-column-list {
  max-height: 55vh;
  overflow: auto;
}
.csv-reorder {
  display: flex;
  flex-direction: column;
  margin-top: 2px;
}
.csv-column-options {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 6px;
}
</style>
