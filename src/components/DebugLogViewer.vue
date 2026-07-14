<script setup lang="ts">
// Debug-log viewer for power users & developers. Fetches the raw log text,
// parses each line into { date, time, level, service, message }, and lets you
// narrow it down by date range, service, level and free-text search. Also shows
// how much storage the log is using so you can decide when to clear it.
import { computed, ref, watch } from "vue";
import { api } from "../lib/api";
import { formatBytes } from "../lib/format";
import { cycleTri, emptyTri, triActive, triMatchesKey, triStateOf, type TriFilter } from "../lib/tri-filter";
import DateRangeField from "./DateRangeField.vue";

const props = defineProps<{ modelValue: boolean }>();
const emit = defineEmits<{ (e: "update:modelValue", v: boolean): void }>();

const show = computed({
  get: () => props.modelValue,
  set: (v) => emit("update:modelValue", v),
});

interface LogEntry {
  raw: string;
  date: string; // YYYY-MM-DD ("" if unparseable)
  time: string; // HH:MM:SS.mmm
  level: string; // DEBUG / INFO / WARN / ERROR / —
  service: string;
  message: string;
}

// Current format: "2026-07-09 14:23:01.123  INFO   expense    <message>".
const NEW_LINE =
  /^(\d{4}-\d{2}-\d{2}) (\d{2}:\d{2}:\d{2}\.\d{3})\s+(\S+)\s+(\S+)\s+([\s\S]*)$/;
// Legacy format (older builds): "2026-07-09T14:23:01+00:00  <message>".
const LEGACY_LINE = /^(\d{4}-\d{2}-\d{2})T\S+\s+([\s\S]*)$/;

function parse(text: string): LogEntry[] {
  const out: LogEntry[] = [];
  for (const raw of text.split("\n")) {
    if (!raw.trim()) continue;
    const m = NEW_LINE.exec(raw);
    if (m) {
      out.push({ raw, date: m[1], time: m[2], level: m[3], service: m[4], message: m[5] });
      continue;
    }
    const l = LEGACY_LINE.exec(raw);
    if (l) {
      out.push({ raw, date: l[1], time: "", level: "—", service: "—", message: l[2] });
      continue;
    }
    out.push({ raw, date: "", time: "", level: "—", service: "—", message: raw });
  }
  return out;
}

const entries = ref<LogEntry[]>([]);
const sizeBytes = ref(0);
const enabled = ref(false);
const loading = ref(false);

// filters — services/levels are tri-state (tap: include → exclude → off).
const from = ref("");
const to = ref("");
const serviceFilter = ref<TriFilter<string>>(emptyTri());
const levelFilter = ref<TriFilter<string>>(emptyTri());
const search = ref("");

const services = computed(() =>
  [...new Set(entries.value.map((e) => e.service))].filter((s) => s !== "—").sort()
);
const levels = computed(() =>
  [...new Set(entries.value.map((e) => e.level))].filter((l) => l !== "—").sort()
);

const filtered = computed(() => {
  // q-input `clearable` sets the model to null on X — coalesce so .trim() is safe.
  const q = (search.value ?? "").trim().toLowerCase();
  const rows = entries.value.filter((e) => {
    if (from.value && (!e.date || e.date < from.value)) return false;
    if (to.value && (!e.date || e.date > to.value)) return false;
    if (!triMatchesKey(serviceFilter.value, e.service)) return false;
    if (!triMatchesKey(levelFilter.value, e.level)) return false;
    if (q && !e.raw.toLowerCase().includes(q)) return false;
    return true;
  });
  // Newest first — the common "what just happened" question.
  return rows.reverse();
});

const hasFilters = computed(
  () =>
    !!from.value ||
    !!to.value ||
    triActive(serviceFilter.value) ||
    triActive(levelFilter.value) ||
    !!(search.value ?? "").trim()
);

function clearFilters(): void {
  from.value = "";
  to.value = "";
  serviceFilter.value = emptyTri();
  levelFilter.value = emptyTri();
  search.value = "";
}

function levelColor(level: string): string {
  if (level === "ERROR") return "negative";
  if (level === "WARN") return "warning";
  if (level === "INFO") return "primary";
  if (level === "DEBUG") return "grey-8";
  return "grey-6";
}

const LEVEL_HEX: Record<string, string> = {
  ERROR: "#FF3B30",
  WARN: "#FF9500",
  INFO: "#2B6FF0",
  DEBUG: "#636366",
};
function levelHex(level: string): string {
  return LEVEL_HEX[level] ?? "#8E8E93";
}

// Tri-state chip appearance: filled accent when included, red outline when
// excluded, plain outline when off.
function chipStyle(accent: string, state: "off" | "include" | "exclude"): Record<string, string> {
  if (state === "include") return { backgroundColor: accent, borderColor: accent, color: "#fff" };
  if (state === "exclude") return { borderColor: "#FF3B30", color: "#FF3B30" };
  return { borderColor: accent, color: accent };
}

function displayStamp(entry: LogEntry): string {
  return entry.date && entry.time
    ? `${entry.date} ${entry.time}`
    : entry.time || entry.date;
}

async function load(): Promise<void> {
  loading.value = true;
  try {
    const [text, info] = await Promise.all([api.logContent(), api.logInfo()]);
    entries.value = parse(text);
    sizeBytes.value = info.size_bytes;
    enabled.value = info.enabled;
  } finally {
    loading.value = false;
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) void load();
  }
);
</script>

<template>
  <q-dialog v-model="show">
    <q-card class="log-card">
      <q-card-section class="row items-center q-pb-sm">
        <div>
          <div class="text-h6">Debug log</div>
          <div class="text-caption text-grey-7">
            {{ entries.length }} entries · {{ formatBytes(sizeBytes) }} on disk
          </div>
        </div>
        <q-space />
        <q-btn flat round dense icon="refresh" :loading="loading" aria-label="Reload" @click="load" />
        <q-btn v-close-popup flat round dense icon="close" aria-label="Close" />
      </q-card-section>

      <q-banner v-if="!enabled" dense class="log-off-banner text-caption">
        <template #avatar><q-icon name="info" color="grey-7" /></template>
        Debug logging is off — enable it in Settings to record new backend calls.
      </q-banner>

      <q-card-section class="q-py-sm log-filters">
        <DateRangeField v-model:from="from" v-model:to="to" label="Filter by date" />
        <div class="q-mt-sm">
          <div class="metric-label q-mb-xs">Services · tap to cycle include → exclude → off</div>
          <div v-if="services.length" class="log-chip-row">
            <button
              v-for="s in services"
              :key="s"
              type="button"
              class="log-chip"
              :class="triStateOf(serviceFilter, s)"
              :style="chipStyle('#2B6FF0', triStateOf(serviceFilter, s))"
              @click="serviceFilter = cycleTri(serviceFilter, s)"
            >
              <q-icon v-if="triStateOf(serviceFilter, s) === 'include'" name="check" size="13px" class="q-mr-xs" />
              <q-icon v-else-if="triStateOf(serviceFilter, s) === 'exclude'" name="block" size="13px" class="q-mr-xs" />
              {{ s }}
            </button>
          </div>
          <div v-else class="text-caption text-grey-6">No services logged yet.</div>
        </div>
        <div class="q-mt-sm">
          <div class="metric-label q-mb-xs">Levels</div>
          <div v-if="levels.length" class="log-chip-row">
            <button
              v-for="l in levels"
              :key="l"
              type="button"
              class="log-chip"
              :class="triStateOf(levelFilter, l)"
              :style="chipStyle(levelHex(l), triStateOf(levelFilter, l))"
              @click="levelFilter = cycleTri(levelFilter, l)"
            >
              <q-icon v-if="triStateOf(levelFilter, l) === 'include'" name="check" size="13px" class="q-mr-xs" />
              <q-icon v-else-if="triStateOf(levelFilter, l) === 'exclude'" name="block" size="13px" class="q-mr-xs" />
              {{ l }}
            </button>
          </div>
          <div v-else class="text-caption text-grey-6">—</div>
        </div>
        <q-input
          v-model="search"
          label="Search calls & messages"
          dense
          outlined
          clearable
          class="q-mt-xs"
        >
          <template #prepend><q-icon name="search" /></template>
        </q-input>
        <div class="row items-center q-mt-xs">
          <div class="text-caption text-grey-7">
            Showing {{ filtered.length }} of {{ entries.length }}
          </div>
          <q-space />
          <q-btn
            v-if="hasFilters"
            flat
            dense
            no-caps
            size="sm"
            label="Clear filters"
            @click="clearFilters"
          />
        </div>
      </q-card-section>

      <q-separator />

      <q-card-section class="log-list">
        <div v-if="filtered.length === 0" class="text-grey-6 text-center q-pa-md">
          {{ entries.length === 0 ? "No activity yet." : "No entries match these filters." }}
        </div>
        <div v-for="(e, i) in filtered" v-else :key="i" class="log-row">
          <div class="log-meta">
            <span class="log-time">{{ displayStamp(e) }}</span>
            <q-badge :color="levelColor(e.level)" :label="e.level" class="log-level" />
            <span class="log-service">{{ e.service }}</span>
          </div>
          <div class="log-message">{{ e.message }}</div>
        </div>
      </q-card-section>
    </q-card>
  </q-dialog>
</template>

<style scoped>
.log-card {
  width: 100%;
  max-width: 640px;
  display: flex;
  flex-direction: column;
  /* Fill the vertical space (not just grow to content) so the log list is a tall,
     scrollable panel even when only a few entries match. */
  height: 92vh;
}
.log-off-banner {
  background: #f2f2f7;
  margin: 0 16px;
  border-radius: 8px;
}
.log-filters {
  flex: 0 0 auto;
}
.log-chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.log-chip {
  display: inline-flex;
  align-items: center;
  padding: 5px 11px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
  background: transparent;
  border: 1.5px solid;
  border-radius: 999px;
  cursor: pointer;
  user-select: none;
}
.log-chip.exclude {
  text-decoration: line-through;
  background: rgba(255, 59, 48, 0.1);
}
.log-list {
  flex: 1 1 auto;
  overflow: auto;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  background: #f2f2f7;
}
.log-row {
  padding: 6px 4px;
  border-bottom: 1px solid rgba(0, 0, 0, 0.06);
}
.log-row:last-child {
  border-bottom: none;
}
.log-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 2px;
}
.log-time {
  color: #636366;
  white-space: nowrap;
}
.log-level {
  font-size: 10px;
  padding: 1px 5px;
}
.log-service {
  color: #1c1c1e;
  font-weight: 600;
}
.log-message {
  color: #1c1c1e;
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.5;
}
</style>
