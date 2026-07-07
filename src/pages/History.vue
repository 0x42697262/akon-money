<script setup lang="ts">
import { ref, computed, watch, onMounted } from "vue";
import { useRouter } from "vue-router";
import { useQuasar } from "quasar";
import { api, type ExpenseRecord, type Tag, type Sort } from "../lib/api";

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
const loading = ref(false);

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

let searchTimer: ReturnType<typeof setTimeout> | undefined;

async function load(): Promise<void> {
  loading.value = true;
  try {
    const res = await api.listExpenses({
      search: search.value || null,
      tag_ids: tagFilter.value,
      from: fromDate.value ? new Date(fromDate.value).toISOString() : null,
      to: toDate.value ? new Date(toDate.value + "T23:59:59").toISOString() : null,
      sort: sort.value,
      page: page.value - 1,
      page_size: pageSize,
    });
    items.value = res.items;
    total.value = res.total;
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  } finally {
    loading.value = false;
  }
}

function goPage(p: number): void {
  page.value = p;
  load();
}

function formatDate(iso: string): string {
  return new Date(iso).toLocaleDateString(undefined, {
    month: "short",
    day: "numeric",
    year: "numeric",
  });
}

function edit(e: ExpenseRecord): void {
  router.push(`/expense/${e.id}/edit`);
}

function confirmDelete(e: ExpenseRecord): void {
  $q.dialog({
    title: "Delete expense",
    message: `Delete "${e.description || e.amount_display}"? This can't be undone.`,
    cancel: true,
    ok: { label: "Delete", color: "negative" },
  }).onOk(async () => {
    try {
      await api.deleteExpense(e.id);
      $q.notify({ type: "positive", message: "Deleted" });
      if (items.value.length === 1 && page.value > 1) goPage(page.value - 1);
      else load();
    } catch (err) {
      $q.notify({ type: "negative", message: String(err) });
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
      placeholder="Search description, merchant, notes, tag…"
      class="q-mb-sm"
    >
      <template #prepend><q-icon name="search" /></template>
    </q-input>

    <div v-if="showFilters" class="card q-pa-md q-mb-sm">
      <q-select
        v-model="sort"
        :options="sortOptions"
        emit-value
        map-options
        label="Sort by"
        dense
        outlined
      />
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

    <q-list v-if="items.length" class="card" separator>
      <q-item
        v-for="e in items"
        :key="e.id"
        clickable
        @click="edit(e)"
      >
        <q-item-section>
          <q-item-label class="text-weight-medium">
            {{ e.description || "(no description)" }}
          </q-item-label>
          <q-item-label caption>{{ formatDate(e.spent_at) }}</q-item-label>
          <div v-if="e.tags.length" class="row q-gutter-xs q-mt-xs">
            <q-badge
              v-for="t in e.tags"
              :key="t.id"
              :style="{ backgroundColor: t.color }"
              :label="t.name"
            />
          </div>
        </q-item-section>
        <q-item-section side top>
          <div class="text-weight-bold text-body1">{{ e.amount_display }}</div>
          <q-btn flat round dense icon="more_vert" @click.stop>
            <q-menu>
              <q-list style="min-width: 120px">
                <q-item v-close-popup clickable @click="edit(e)">
                  <q-item-section>Edit</q-item-section>
                </q-item>
                <q-item v-close-popup clickable @click="confirmDelete(e)">
                  <q-item-section class="text-negative">Delete</q-item-section>
                </q-item>
              </q-list>
            </q-menu>
          </q-btn>
        </q-item-section>
      </q-item>
    </q-list>

    <div v-else class="card q-pa-lg text-center text-grey-6">
      No expenses yet. Tap <q-icon name="add_circle" /> to add one.
    </div>

    <div v-if="pageCount > 1" class="row justify-center q-mt-md">
      <q-pagination
        :model-value="page"
        :max="pageCount"
        :max-pages="7"
        boundary-numbers
        @update:model-value="goPage"
      />
    </div>
  </q-page>
</template>
