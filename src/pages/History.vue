<script setup lang="ts">
import { ref, computed, watch, onMounted } from "vue";
import { useRouter } from "vue-router";
import { useQuasar } from "quasar";
import { api, type ExpenseRecord, type Tag, type Sort } from "../lib/api";
import { showTransactionIds } from "../lib/settings";
import ExpenseItem from "../components/ExpenseItem.vue";
import { notify } from "../lib/notify";

const router = useRouter();
const $q = useQuasar();

const search = ref("");
const sort = ref<Sort>("newest");
const tagFilter = ref<number[]>([]);
const fromDate = ref("");
const toDate = ref("");
const showFilters = ref(false);

const page = ref(1); // q-pagination is 1-based; backend is 0-based
const pageSize = 20;
const total = ref(0);
const items = ref<ExpenseRecord[]>([]);
const allTags = ref<Tag[]>([]);

const sortOptions = [
  { label: "Newest", value: "newest" },
  { label: "Oldest", value: "oldest" },
  { label: "Highest amount", value: "highest_amount" },
  { label: "Lowest amount", value: "lowest_amount" },
];

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / pageSize)));
const tagOptions = computed(() =>
  allTags.value.map((t) => ({ label: t.name, value: t.id }))
);

// The list is grouped into month sections only when it's in chronological order
// (Newest/Oldest); amount sorts stay a single flat list so months don't fragment.
const isChrono = computed(() => sort.value === "newest" || sort.value === "oldest");

function monthKey(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`;
}
const currentMonthKey = monthKey(new Date());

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

async function load(): Promise<void> {
  try {
    const res = await api.listExpenses({
      search: search.value || null,
      tag_ids: tagFilter.value,
      from: fromDate.value || null,
      to: toDate.value || null,
      sort: sort.value,
      page: page.value - 1,
      page_size: pageSize,
    });
    items.value = res.items;
    total.value = res.total;
  } catch (e) {
    notify($q,{ type: "negative", message: String(e) });
  }
}

function goPage(p: number): void {
  page.value = p;
  load();
}

// Jump straight to a page number — the q-pagination "…" is not clickable, so
// this covers the middle pages it collapses.
const jumpPage = ref("");
function jumpTo(): void {
  const p = Math.round(Number(jumpPage.value));
  if (Number.isFinite(p) && p >= 1) goPage(Math.min(pageCount.value, p));
  jumpPage.value = "";
}

function edit(e: ExpenseRecord): void {
  router.push(`/expense/${e.id}/edit`);
}

function confirmDelete(e: ExpenseRecord): void {
  $q.dialog({
    title: "Delete expense",
    message: `Delete this ${e.amount_display} expense? This can't be undone.`,
    cancel: true,
    ok: { label: "Delete", color: "negative" },
  }).onOk(async () => {
    try {
      await api.deleteExpense(e.id);
      notify($q,{ type: "positive", message: "Deleted" });
      if (items.value.length === 1 && page.value > 1) goPage(page.value - 1);
      else load();
    } catch (err) {
      notify($q,{ type: "negative", message: String(err) });
    }
  });
}

watch([sort, tagFilter, fromDate, toDate], () => {
  page.value = 1;
  load();
});
watch(search, () => {
  clearTimeout(searchTimer);
  searchTimer = setTimeout(() => {
    page.value = 1;
    load();
  }, 250);
});

onMounted(async () => {
  try {
    allTags.value = await api.listTags();
  } catch {
    /* non-fatal */
  }
  load();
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
        :icon="showFilters ? 'filter_list_off' : 'filter_list'"
        @click="showFilters = !showFilters"
      />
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
      <q-select v-model="sort" :options="sortOptions" emit-value map-options label="Sort by" dense outlined />
      <q-select
        v-model="tagFilter"
        :options="tagOptions"
        emit-value
        map-options
        multiple
        use-chips
        label="Filter by tags"
        dense
        outlined
        class="q-mt-md"
      />
      <div class="row q-col-gutter-sm q-mt-xs">
        <q-input v-model="fromDate" type="date" label="From" dense outlined class="col" />
        <q-input v-model="toDate" type="date" label="To" dense outlined class="col" />
      </div>
    </div>

    <div class="text-caption text-grey-6 q-mb-xs">{{ total }} expense(s)</div>

    <template v-if="items.length">
      <div v-for="g in groups" :key="g.key">
        <div v-if="g.label" class="month-head" :class="{ 'month-head-current': g.isCurrent }">
          <span>{{ g.label }}</span>
          <span v-if="g.isCurrent" class="month-now">This month</span>
        </div>
        <div class="card q-mb-md">
          <ExpenseItem
            v-for="(e, i) in g.items"
            :key="e.id"
            :expense="e"
            :divided="i > 0"
            :show-id="showTransactionIds"
            @edit="edit"
            @delete="confirmDelete"
          />
        </div>
      </div>
    </template>

    <div v-else class="card q-pa-lg text-center text-grey-6">
      No expenses yet. Tap <q-icon name="add_circle" /> to add one.
    </div>

    <div v-if="pageCount > 1" class="column items-center q-gutter-sm q-mt-md">
      <q-pagination
        :model-value="page"
        :max="pageCount"
        :max-pages="7"
        boundary-numbers
        @update:model-value="goPage"
      />
      <div v-if="pageCount > 7" class="row items-center q-gutter-xs">
        <span class="text-caption text-grey-6">Go to page</span>
        <q-input
          v-model="jumpPage"
          type="number"
          inputmode="numeric"
          dense
          outlined
          :placeholder="String(page)"
          class="jump-input"
          @keyup.enter="jumpTo"
        />
        <span class="text-caption text-grey-6">of {{ pageCount }}</span>
        <q-btn dense flat color="primary" label="Go" :disable="!jumpPage" @click="jumpTo" />
      </div>
    </div>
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
.jump-input {
  width: 76px;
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
</style>
