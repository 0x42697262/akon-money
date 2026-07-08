<script setup lang="ts">
import { ref, onMounted } from "vue";
import { useQuasar } from "quasar";
import { save, open } from "@tauri-apps/plugin-dialog";
import { readFile } from "@tauri-apps/plugin-fs";
import { getVersion } from "@tauri-apps/api/app";
import { api, type DbStats, type LogInfo } from "../lib/api";
import { modifiableTagIds, showTransactionIds } from "../lib/settings";

const $q = useQuasar();
const stats = ref<DbStats | null>(null);
const logInfo = ref<LogInfo | null>(null);
const version = ref("");
const showLog = ref(false);
const logText = ref("");

async function loadStats(): Promise<void> {
  try {
    stats.value = await api.dbStats();
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  }
}

function formatBytes(n: number): string {
  if (n < 1024) return `${n} B`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
  return `${(n / (1024 * 1024)).toFixed(2)} MB`;
}

async function loadLog(): Promise<void> {
  try {
    logInfo.value = await api.logInfo();
  } catch {
    /* non-fatal */
  }
}

async function viewLog(): Promise<void> {
  try {
    logText.value = (await api.logContent()).trim() || "No activity yet.";
    showLog.value = true;
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  }
}

async function exportLog(): Promise<void> {
  const dest = await save({
    defaultPath: "akon-money-activity.log",
    filters: [{ name: "Log", extensions: ["log", "txt"] }],
  });
  if (!dest) return;
  try {
    await api.exportLog(dest);
    $q.notify({ type: "positive", message: "Activity log exported" });
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  }
}

async function exportDb(): Promise<void> {
  const dest = await save({
    defaultPath: "akon-money-backup.db",
    filters: [{ name: "SQLite", extensions: ["db"] }],
  });
  if (!dest) return;
  try {
    await api.exportDb(dest);
    $q.notify({ type: "positive", message: "Database exported" });
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  }
}

async function exportCsv(): Promise<void> {
  const dest = await save({
    defaultPath: "expenses.csv",
    filters: [{ name: "CSV", extensions: ["csv"] }],
  });
  if (!dest) return;
  try {
    await api.exportCsv(dest);
    $q.notify({ type: "positive", message: "CSV exported" });
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  }
}

async function importDb(): Promise<void> {
  const src = await open({
    multiple: false,
    filters: [{ name: "SQLite", extensions: ["db"] }],
  });
  if (!src || typeof src !== "string") return;
  let bytes: number[] = [];
  try {
    bytes = Array.from(await readFile(src));
    await api.validateImportBytes(bytes);
  } catch (e) {
    $q.notify({ type: "negative", message: `Invalid backup: ${e}` });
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
      await loadStats();
      $q.notify({ type: "positive", message: "Database imported" });
    } catch (e) {
      $q.notify({ type: "negative", message: String(e) });
    }
  });
}

async function clearLog(): Promise<void> {
  $q.dialog({
    title: "Clear activity log",
    message: "Clear all activity log entries? This can't be undone.",
    cancel: true,
    ok: { label: "Clear", color: "negative" },
  }).onOk(async () => {
    try {
      await api.clearLog();
      logText.value = "No activity yet.";
      showLog.value = false;
      await loadLog();
      $q.notify({ type: "positive", message: "Activity log cleared" });
    } catch (e) {
      $q.notify({ type: "negative", message: String(e) });
    }
  });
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
          <q-checkbox v-model="showTransactionIds" />
        </q-item-section>
      </q-item>
      <q-item tag="label">
        <q-item-section>
          <q-item-label>Modifiable tag IDs</q-item-label>
          <q-item-label caption>Allow editing tag IDs in the Tags screen</q-item-label>
        </q-item-section>
        <q-item-section side>
          <q-checkbox v-model="modifiableTagIds" />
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
    </div>

    <div class="card q-mb-md">
      <q-item-label header>Activity log</q-item-label>
      <q-item>
        <q-item-section>
          <q-item-label>Events logged</q-item-label>
          <q-item-label caption>Stored separately from your data (no transaction details)</q-item-label>
        </q-item-section>
        <q-item-section side>{{ logInfo?.entries ?? "…" }}</q-item-section>
      </q-item>
      <q-item clickable @click="viewLog">
        <q-item-section avatar><q-icon name="visibility" color="primary" /></q-item-section>
        <q-item-section>View activity log</q-item-section>
      </q-item>
      <q-item clickable @click="exportLog">
        <q-item-section avatar><q-icon name="description" color="primary" /></q-item-section>
        <q-item-section>Export activity log</q-item-section>
      </q-item>
      <q-item clickable @click="clearLog">
        <q-item-section avatar><q-icon name="delete_sweep" color="negative" /></q-item-section>
        <q-item-section>Clear activity log</q-item-section>
      </q-item>
    </div>

    <div class="text-center text-grey-6 text-caption">
      Akon Money · v{{ version || "dev" }}
    </div>

    <q-dialog v-model="showLog">
      <q-card class="log-card">
        <q-card-section class="row items-center q-pb-none">
          <div class="text-h6">Activity log</div>
          <q-space />
          <q-btn v-close-popup flat round dense icon="close" />
        </q-card-section>
        <q-card-section>
          <pre class="log-text">{{ logText }}</pre>
        </q-card-section>
      </q-card>
    </q-dialog>
  </q-page>
</template>

<style scoped>
.log-card {
  width: 100%;
  max-width: 560px;
}
.log-text {
  margin: 0;
  max-height: 60vh;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  line-height: 1.5;
  color: #1c1c1e;
  background: #f2f2f7;
  border-radius: 10px;
  padding: 12px;
}
</style>
