<script setup lang="ts">
import { ref, computed, watch, onMounted, nextTick } from "vue";
import { useRouter, onBeforeRouteLeave } from "vue-router";
import { useQuasar } from "quasar";
import { storeToRefs } from "pinia";
import { api, type ExpenseRecord, type Sort, type Tag } from "../lib/api";
import { isSpendingExpense } from "../lib/analytics";
import { money } from "../lib/format";
import ExpenseItem from "../components/ExpenseItem.vue";
import DateRangeField from "../components/DateRangeField.vue";
import TagPicker from "../components/TagPicker.vue";
import SelectSheet from "../components/SelectSheet.vue";
import BottomSheet from "../components/BottomSheet.vue";
import { notify } from "../lib/notify";
import { errorMessage } from "../lib/errors";
import { debugErrorKind, debugLog } from "../lib/debug-log";
import { useConfirmDelete } from "../composables/useConfirmDelete";
import { useExpensesStore } from "../stores/expenses";
import { useSettingsStore } from "../stores/settings";
import { useCategoriesStore } from "../stores/categories";
// Filter/search/sort/page/scroll state lives in a store so it persists when
// you leave History and come back.
import { useHistoryFilterStore } from "../stores/history-filter";
import { applyTagEdit, needsTagEdit } from "../lib/tag-edit";
import { cycleTri, emptyTri, triActive, triStateOf } from "../lib/tri-filter";

const router = useRouter();
const $q = useQuasar();

const expensesStore = useExpensesStore();
const { records } = storeToRefs(expensesStore);
const { ensureLoaded, invalidate } = expensesStore;
const { showTransactionIds } = storeToRefs(useSettingsStore());
const historyFilter = useHistoryFilterStore();
const { search, sort, tagTri, fromDate, toDate, showFilters, page, scrollY, selectedTagIds, excludedTagIds } =
  storeToRefs(historyFilter);
const { reset: resetHistoryFilters, matches: matchesHistoryFilters } = historyFilter;
const { ordered: orderedCategories } = useCategoriesStore();

const pageSize = 20;
const total = ref(0);
const items = ref<ExpenseRecord[]>([]);
const allTags = ref<Tag[]>([]);

const sortOptions: { label: string; value: Sort }[] = [
  { label: "Newest", value: "newest" },
  { label: "Oldest", value: "oldest" },
  { label: "Highest amount", value: "highest_amount" },
  { label: "Lowest amount", value: "lowest_amount" },
];

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / pageSize)));

// Tags grouped under their category header, ordered like the tag picker, for the
// filter bottom sheet.
const groupedTags = computed<[string, Tag[]][]>(() => {
  const order = orderedCategories(allTags.value.map((t) => t.category));
  const groups: Record<string, Tag[]> = {};
  for (const t of allTags.value) (groups[t.category] ??= []).push(t);
  return Object.entries(groups).sort((a, b) => {
    const ia = order.indexOf(a[0]);
    const ib = order.indexOf(b[0]);
    return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib);
  });
});

// Tri-state tag filter: tap a tag to cycle include → exclude → off.
function tagState(id: number): "off" | "include" | "exclude" {
  return triStateOf(tagTri.value, id);
}
function cycleTag(id: number): void {
  tagTri.value = cycleTri(tagTri.value, id);
}
function clearTagFilter(): void {
  tagTri.value = emptyTri();
}
function tagChipStyle(t: Tag): Record<string, string> {
  const st = tagState(t.id);
  if (st === "include") return { backgroundColor: t.color, borderColor: t.color, color: "#fff" };
  if (st === "exclude") return { borderColor: "#FF3B30", color: "#FF3B30" };
  return { borderColor: t.color, color: t.color };
}
const tagFilterSummary = computed(() => {
  const inc = selectedTagIds.value.length;
  const exc = excludedTagIds.value.length;
  if (!inc && !exc) return "All tags";
  const parts: string[] = [];
  if (inc) parts.push(`${inc} included`);
  if (exc) parts.push(`${exc} excluded`);
  return parts.join(" · ");
});

// The list is grouped into month sections only when it's in chronological order
// (Newest/Oldest); amount sorts stay a single flat list so months don't fragment.
const isChrono = computed(() => sort.value === "newest" || sort.value === "oldest");

function monthKey(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`;
}
const currentMonthKey = monthKey(new Date());

// True per-month *spending* totals under the active filters, keyed YYYY-MM.
// Computed from the shared full history (not just the current page) so a month
// header shows the whole month's spend — matching the drill-down it opens.
// Ignored expenses (transfer-only, e.g. Savings) are excluded, consistent with
// the app's spending totals elsewhere.
const monthTotals = computed<Map<string, number>>(() => {
  const map = new Map<string, number>();
  for (const e of records.value) {
    if (!matchesHistoryFilters(e) || !isSpendingExpense(e)) continue;
    const key = monthKey(new Date(e.spent_at));
    map.set(key, (map.get(key) ?? 0) + e.amount_minor / 10 ** e.currency_exponent);
  }
  return map;
});

interface MonthGroup {
  key: string;
  label: string;
  isCurrent: boolean;
  items: ExpenseRecord[];
}

const groups = computed<MonthGroup[]>(() => {
  if (!isChrono.value) {
    return items.value.length
      ? [{ key: "all", label: "", isCurrent: false, items: items.value }]
      : [];
  }
  const out: MonthGroup[] = [];
  for (const e of items.value) {
    const d = new Date(e.spent_at);
    const key = monthKey(d);
    let g = out[out.length - 1];
    if (!g || g.key !== key) {
      g = {
        key,
        label: d.toLocaleDateString(undefined, { month: "long", year: "numeric" }),
        isCurrent: key === currentMonthKey,
        items: [],
      };
      out.push(g);
    }
    g.items.push(e);
  }
  return out;
});

let searchTimer: ReturnType<typeof setTimeout> | undefined;
let resettingFilters = false;

// ── Multi-select bulk tag edit ──────────────────────────────────────────────
const selectMode = ref(false);
// Selected rows keyed by id, holding the full record so a bulk edit can span
// pages — the rows you picked on other pages are no longer in `items`, so we
// can't reconstruct them from the current page alone.
const selected = ref<Map<number, ExpenseRecord>>(new Map());
const bulkDialog = ref<null | "add" | "remove">(null);
const bulkTagIds = ref<number[]>([]);
const applying = ref(false);
const tagSheet = ref(false); // tag tri-state filter bottom sheet

const selectedCount = computed(() => selected.value.size);
const allSelected = computed(
  () => items.value.length > 0 && items.value.every((e) => selected.value.has(e.id))
);

function toggleSelectMode(): void {
  selectMode.value = !selectMode.value;
  if (!selectMode.value) clearSelection();
}
function toggleSelect(e: ExpenseRecord): void {
  const next = new Map(selected.value);
  if (next.has(e.id)) next.delete(e.id);
  else next.set(e.id, e);
  selected.value = next;
}
// "Select all" adds the whole current page to the selection, keeping rows
// already picked on other pages.
function selectAllVisible(): void {
  const next = new Map(selected.value);
  for (const e of items.value) next.set(e.id, e);
  selected.value = next;
}
function clearSelection(): void {
  selected.value = new Map();
}
function openBulk(mode: "add" | "remove"): void {
  if (selectedCount.value === 0) return;
  bulkTagIds.value = [];
  bulkDialog.value = mode;
}

// Apply the picked tags to every selected expense (across all pages). `update_expense`
// replaces the whole tag set, so we recompute each row's tag_ids: union for add,
// difference for remove. Both are idempotent, and rows already in the target state
// are skipped so we don't rewrite untouched transactions.
async function applyBulk(): Promise<void> {
  const mode = bulkDialog.value;
  const picked = bulkTagIds.value;
  if (!mode || picked.length === 0) return;
  const targets = [...selected.value.values()];
  applying.value = true;
  let changed = 0;
  try {
    for (const e of targets) {
      const existing = e.tags.map((t) => t.id);
      if (!needsTagEdit(existing, picked, mode)) continue;
      const tag_ids = applyTagEdit(existing, picked, mode);
      await api.updateExpense(e.id, {
        amount_minor: e.amount_minor,
        notes: e.notes,
        spent_at: e.spent_at,
        tag_ids,
      });
      changed += 1;
    }
    notify($q, {
      type: "positive",
      message: changed
        ? `${mode === "add" ? "Added tags to" : "Removed tags from"} ${changed} transaction(s)`
        : "No transactions needed changing",
    });
    debugLog("INFO", "history", "bulk_tag_edit_completed", {
      mode,
      selected: targets.length,
      picked_tags: picked.length,
      changed,
    });
  } catch (err) {
    // Some rows may already be updated; the finally block reloads so the list
    // reflects whatever actually persisted.
    notify($q, { type: "negative", message: errorMessage(err) });
    debugLog("ERROR", "history", "bulk_tag_edit_partial", {
      mode,
      selected: targets.length,
      picked_tags: picked.length,
      changed,
      error_kind: debugErrorKind(err),
    });
  } finally {
    if (changed > 0) invalidate();
    bulkDialog.value = null;
    selectMode.value = false;
    applying.value = false;
    clearSelection();
    await load();
  }
}

async function load(): Promise<void> {
  try {
    const res = await api.listExpenses({
      search: (search.value ?? "").trim() || null,
      tag_ids: selectedTagIds.value,
      exclude_tag_ids: excludedTagIds.value,
      from: fromDate.value || null,
      to: toDate.value || null,
      sort: sort.value,
      page: page.value - 1,
      page_size: pageSize,
    });
    items.value = res.items;
    total.value = res.total;
    // Keep the shared history (used for the month-header totals) fresh; a no-op
    // when recently loaded, a refetch after a mutation invalidated it.
    void ensureLoaded().catch(() => {});
  } catch (e) {
    notify($q,{ type: "negative", message: errorMessage(e) });
  }
}

function goPage(p: number): void {
  page.value = p;
  // Pagination is in-page (no route change), so scrollBehavior doesn't fire —
  // jump back to the top so the new page starts at the first row.
  window.scrollTo({ top: 0 });
  load();
}

// Tapping the current page number (or a "…" gap) opens a go-to-page prompt —
// q-pagination has no built-in way to reach the pages its ellipsis collapses.
function promptPage(): void {
  $q.dialog({
    title: "Go to page",
    message: `Enter a page between 1 and ${pageCount.value}.`,
    prompt: { model: String(page.value), type: "number" },
    cancel: true,
  }).onOk((v: string) => {
    const p = Math.round(Number(v));
    if (Number.isFinite(p) && p >= 1) goPage(Math.min(pageCount.value, p));
  });
}

// q-pagination gives no per-button hooks, so catch clicks on the wrapper: the
// active page button (its label equals the current page) and the "…" gap
// buttons both open the prompt. Other numbers keep their normal behavior.
function onPaginationClick(ev: Event): void {
  const btn = (ev.target as HTMLElement).closest("button");
  const label = btn?.textContent?.trim();
  if (label === String(page.value) || label === "…") {
    ev.preventDefault();
    ev.stopPropagation();
    promptPage();
  }
}

function edit(e: ExpenseRecord): void {
  router.push({ path: `/expense/${e.id}/edit`, query: { returnTo: "history" } });
}

// A month header drills into that month (weeks → days → transactions).
function openMonth(key: string): void {
  router.push(`/history/${key}`);
}

function toggleFilters(): void {
  showFilters.value = !showFilters.value;
  if (showFilters.value) return;

  resettingFilters = true;
  clearTimeout(searchTimer);
  resetHistoryFilters();
  clearSelection();
  void nextTick(() => {
    resettingFilters = false;
    load();
  });
}

const confirmDelete = useConfirmDelete(() => {
  if (items.value.length === 1 && page.value > 1) goPage(page.value - 1);
  else load();
});

// Changing the filter set (not just paginating) redefines the result, so drop
// the current selection; pagination via goPage keeps it.
watch([sort, tagTri, fromDate, toDate], () => {
  if (resettingFilters) return;
  page.value = 1;
  clearSelection();
  load();
});
watch(search, () => {
  clearTimeout(searchTimer);
  if (resettingFilters) return;
  searchTimer = setTimeout(() => {
    page.value = 1;
    clearSelection();
    load();
  }, 250);
});

// Save the scroll offset whenever we navigate away (edit, drill-in, or a tab
// switch) so returning to History lands where you left off.
onBeforeRouteLeave(() => {
  scrollY.value = window.scrollY;
});

onMounted(async () => {
  try {
    allTags.value = await api.listTags();
  } catch {
    /* non-fatal */
  }
  await load();
  // The list loads asynchronously, so the router's own scroll restoration runs
  // before the rows exist. Restore after the DOM has the full height.
  const y = scrollY.value;
  await nextTick();
  window.requestAnimationFrame(() => window.scrollTo({ top: y }));
});
</script>

<template>
  <q-page class="q-pa-md">
    <div class="row items-center q-mb-sm">
      <div class="text-h5">History</div>
      <q-space />
      <q-btn
        flat
        round
        dense
        :icon="selectMode ? 'close' : 'checklist'"
        :color="selectMode ? 'primary' : undefined"
        aria-label="Select transactions"
        @click="toggleSelectMode"
      />
      <q-btn
        v-if="!selectMode"
        flat
        round
        dense
        :icon="showFilters ? 'filter_list_off' : 'filter_list'"
        @click="toggleFilters"
      />
    </div>

    <div v-if="selectMode" class="card q-pa-sm q-mb-sm select-bar">
      <div class="row items-center">
        <div class="text-weight-medium">{{ selectedCount }} selected</div>
        <q-space />
        <q-btn
          flat
          dense
          no-caps
          size="sm"
          color="primary"
          :label="allSelected ? 'Clear' : 'Select all'"
          :disable="items.length === 0"
          @click="allSelected ? clearSelection() : selectAllVisible()"
        />
      </div>
      <div class="row q-gutter-sm q-mt-xs">
        <q-btn
          unelevated
          no-caps
          dense
          color="primary"
          icon="sell"
          label="Add tags"
          class="col"
          :disable="selectedCount === 0"
          @click="openBulk('add')"
        />
        <q-btn
          outline
          no-caps
          dense
          color="primary"
          icon="backspace"
          label="Remove tags"
          class="col"
          :disable="selectedCount === 0"
          @click="openBulk('remove')"
        />
      </div>
    </div>

    <q-input
      v-model="search"
      dense
      outlined
      clearable
      placeholder="Search note, tag…"
      class="q-mb-sm"
    >
      <template #prepend><q-icon name="search" /></template>
    </q-input>

    <div v-if="showFilters" class="card q-pa-md q-mb-sm">
      <SelectSheet v-model="sort" :options="sortOptions" label="Sort by" dense />
      <!-- Tri-state tag filter: tap a tag to cycle include → exclude → off. The
           button opens a bottom sheet, so the picker feels native on touch. -->
      <div class="q-mt-md">
        <div class="metric-label q-mb-xs">Filter by tags</div>
        <q-btn outline no-caps class="tag-tri-field full-width" color="grey-8" @click="tagSheet = true">
          <div class="row items-center full-width no-wrap">
            <span :class="triActive(tagTri) ? 'text-grey-9' : 'text-grey-6'">{{ tagFilterSummary }}</span>
            <q-space />
            <q-icon name="expand_more" />
          </div>
        </q-btn>
      </div>
      <DateRangeField
        v-model:from="fromDate"
        v-model:to="toDate"
        label="Date range"
        class="q-mt-md"
      />
    </div>

    <div class="text-caption text-grey-6 q-mb-xs">{{ total }} expense(s)</div>

    <template v-if="items.length">
      <div v-for="g in groups" :key="g.key">
        <div
          v-if="g.label"
          class="month-head tappable"
          :class="{ 'month-head-current': g.isCurrent }"
          role="button"
          @click="openMonth(g.key)"
        >
          <span>{{ g.label }}</span>
          <span v-if="g.isCurrent" class="month-now">This month</span>
          <q-space />
          <span v-if="records.length" class="month-total">{{ money(monthTotals.get(g.key) ?? 0) }}</span>
          <q-icon name="chevron_right" size="16px" />
        </div>
        <div class="card q-mb-md">
          <ExpenseItem
            v-for="(e, i) in g.items"
            :key="e.id"
            :expense="e"
            :divided="i > 0"
            :show-id="showTransactionIds"
            :selectable="selectMode"
            :selected="selected.has(e.id)"
            @edit="edit"
            @delete="confirmDelete"
            @toggle-select="toggleSelect"
          />
        </div>
      </div>
    </template>

    <div v-else class="card q-pa-lg text-center text-grey-6">
      No expenses yet. Tap <q-icon name="add_circle" /> to add one.
    </div>

    <div
      v-if="pageCount > 1"
      class="row justify-center q-mt-md history-pagination"
      @click.capture="onPaginationClick"
    >
      <q-pagination
        :model-value="page"
        :max="pageCount"
        :max-pages="7"
        boundary-numbers
        @update:model-value="goPage"
      />
    </div>

    <BottomSheet v-model="tagSheet" title="Filter by tags">
      <div class="tag-tri-menu">
        <div class="row items-center q-mb-sm">
          <div class="text-caption text-grey-6">Tap to cycle: include → exclude → off</div>
          <q-space />
          <q-btn
            v-if="triActive(tagTri)"
            flat
            dense
            no-caps
            size="sm"
            color="primary"
            label="Clear"
            @click="clearTagFilter"
          />
        </div>
        <template v-if="allTags.length">
          <div v-for="[cat, catTags] in groupedTags" :key="cat" class="tag-tri-group">
            <div class="tag-cat-label">{{ cat }}</div>
            <div class="tag-tri-chips">
              <button
                v-for="t in catTags"
                :key="t.id"
                type="button"
                class="tag-tri-chip"
                :class="tagState(t.id)"
                :style="tagChipStyle(t)"
                @click="cycleTag(t.id)"
              >
                <q-icon v-if="tagState(t.id) === 'include'" name="check" size="14px" class="q-mr-xs" />
                <q-icon v-else-if="tagState(t.id) === 'exclude'" name="block" size="14px" class="q-mr-xs" />
                {{ t.name }}
              </button>
            </div>
          </div>
        </template>
        <div v-else class="text-caption text-grey-6 q-pa-sm text-center">No tags yet.</div>
      </div>
    </BottomSheet>

    <q-dialog :model-value="bulkDialog !== null" @update:model-value="bulkDialog = null">
      <q-card class="bulk-card">
        <q-card-section class="q-pb-none">
          <div class="text-h6">{{ bulkDialog === "add" ? "Add tags" : "Remove tags" }}</div>
          <div class="text-caption text-grey-6">
            {{ bulkDialog === "add" ? "Add these tags to" : "Remove these tags from" }}
            {{ selectedCount }} transaction(s).
          </div>
        </q-card-section>
        <q-card-section>
          <TagPicker v-model="bulkTagIds" />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn flat no-caps label="Cancel" :disable="applying" @click="bulkDialog = null" />
          <q-btn
            unelevated
            no-caps
            color="primary"
            :label="bulkDialog === 'add' ? 'Add' : 'Remove'"
            :loading="applying"
            :disable="bulkTagIds.length === 0"
            @click="applyBulk"
          />
        </q-card-actions>
      </q-card>
    </q-dialog>
  </q-page>
</template>

<style scoped>
.month-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  font-weight: 700;
  color: #8e8e93;
  text-transform: uppercase;
  letter-spacing: 0.5px;
  margin: 4px 2px 6px;
}
.month-head-current {
  color: #2b6ff0;
}
.month-head.tappable {
  cursor: pointer;
}
/* The "…" gap buttons ship disabled; re-enable pointer events so tapping one
   reaches the wrapper's capture handler and opens the go-to-page prompt. */
.history-pagination :deep(.q-btn.disabled) {
  pointer-events: auto !important;
  cursor: pointer;
}
.month-now {
  font-size: 10px;
  font-weight: 700;
  color: #fff;
  background: #2b6ff0;
  border-radius: 999px;
  padding: 2px 8px;
  letter-spacing: 0.3px;
}
/* Month total, sitting just left of the drill-in chevron (inherits the header's
   grey, or blue on the current month). */
.month-total {
  font-variant-numeric: tabular-nums;
  margin-right: 2px;
}
.select-bar {
  border: 1px solid rgba(43, 111, 240, 0.25);
}
/* Tri-state tag filter (History) */
.tag-tri-field {
  justify-content: flex-start;
  font-weight: 400;
}
.tag-tri-menu {
  padding: 4px 6px 8px;
}
.tag-cat-label {
  font-size: 11px;
  font-weight: 600;
  color: #8e8e93;
  margin: 10px 0 6px;
  text-transform: uppercase;
  letter-spacing: 0.4px;
}
.tag-tri-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.tag-tri-chip {
  display: inline-flex;
  align-items: center;
  padding: 6px 12px;
  font-size: 13px;
  font-weight: 600;
  line-height: 1;
  background: transparent;
  border: 1.5px solid;
  border-radius: 999px;
  cursor: pointer;
  user-select: none;
  transition: transform 0.08s ease;
}
.tag-tri-chip:active {
  transform: scale(0.94);
}
.tag-tri-chip.exclude {
  text-decoration: line-through;
  background: rgba(255, 59, 48, 0.1);
}
.bulk-card {
  width: 100%;
  max-width: 460px;
}
</style>
