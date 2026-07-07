<script setup lang="ts">
import { ref, onMounted } from "vue";
import { useQuasar } from "quasar";
import { save, open } from "@tauri-apps/plugin-dialog";
import { getVersion } from "@tauri-apps/api/app";
import { api, type DbStats } from "../lib/api";
import { advancedMode } from "../lib/settings";

const $q = useQuasar();
const stats = ref<DbStats | null>(null);
const version = ref("");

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
  try {
    await api.validateImport(src);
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
      await api.importDb(src);
      await loadStats();
      $q.notify({ type: "positive", message: "Database imported" });
    } catch (e) {
      $q.notify({ type: "negative", message: String(e) });
    }
  });
}

onMounted(async () => {
  loadStats();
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
      <q-item tag="label">
        <q-item-section>
          <q-item-label>Advanced mode</q-item-label>
          <q-item-label caption>Show notes, merchant, recurring, and extra options</q-item-label>
        </q-item-section>
        <q-item-section side>
          <q-toggle v-model="advancedMode" />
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

    <div class="text-center text-grey-6 text-caption">
      akon · v{{ version || "dev" }}
    </div>
  </q-page>
</template>
