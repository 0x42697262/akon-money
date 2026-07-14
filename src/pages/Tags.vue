<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
import { useQuasar } from "quasar";
import { storeToRefs } from "pinia";
import { api, type Tag } from "../lib/api";
import { notify } from "../lib/notify";
import { errorMessage } from "../lib/errors";
import { debugErrorKind, debugLog } from "../lib/debug-log";
import ChipPicker from "../components/ChipPicker.vue";
import BottomSheet from "../components/BottomSheet.vue";
import { useCategoriesStore } from "../stores/categories";
import { useExpensesStore } from "../stores/expenses";
import { useSettingsStore } from "../stores/settings";

const $q = useQuasar();
const { invalidate } = useExpensesStore();
const { modifiableTagIds } = storeToRefs(useSettingsStore());
const categoriesStore = useCategoriesStore();
const {
  add: addCategory,
  remove: removeCategory,
  rename: renameStoredCategory,
  ordered: orderedCategories,
} = categoriesStore;
const tags = ref<Tag[]>([]);
const showEditor = ref(false);
const editing = ref<Tag | null>(null);
const idInput = ref("");
const nameInput = ref("");
const colorInput = ref("#2B6FF0");
const categoryInput = ref("Custom");
const isTransferInput = ref(false);
const showCategoryManager = ref(false);
const newCategory = ref("");
const colorSheet = ref(false);

const palette = [
  "#FF9500", "#30B0C7", "#AF52DE", "#34C759", "#FF3B30",
  "#5856D6", "#A2845E", "#FF2D55", "#8E8E93", "#2B6FF0",
];

// Categories the user manages (localStorage), unioned with any already on a tag.
const availableCategories = computed(() =>
  orderedCategories(tags.value.map((t) => t.category))
);

// Chip options for the tag editor's category picker.
const categoryOptions = computed(() =>
  availableCategories.value.map((c) => ({ label: c, value: c }))
);

// ChipPicker's model is `string | string[]`; the category is always a single
// string, so reconcile through a computed (mirrors the metrics tabs' pattern).
const categoryModel = computed<string | string[]>({
  get: () => categoryInput.value,
  set: (v) => {
    categoryInput.value = Array.isArray(v) ? v[0] ?? "Custom" : v;
  },
});

// Create-and-select a category from the editor without leaving the tag dialog.
// `addCategory` no-ops if it already exists; either way we select the canonical
// (existing-cased) name.
function pickOrCreateCategory(name: string): void {
  const n = name.trim();
  if (!n) return;
  addCategory(n);
  categoryInput.value =
    availableCategories.value.find((c) => c.toLowerCase() === n.toLowerCase()) ?? n;
}

// Tags grouped under their category header, ordered like the tag picker.
const grouped = computed<[string, Tag[]][]>(() => {
  const order = availableCategories.value;
  const groups: Record<string, Tag[]> = {};
  for (const t of tags.value) (groups[t.category] ??= []).push(t);
  return Object.entries(groups).sort((a, b) => {
    const ia = order.indexOf(a[0]);
    const ib = order.indexOf(b[0]);
    return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib);
  });
});

async function load(): Promise<void> {
  try {
    tags.value = await api.listTags();
  } catch (e) {
    notify($q,{ type: "negative", message: errorMessage(e) });
  }
}

function openNew(): void {
  editing.value = null;
  idInput.value = "";
  nameInput.value = "";
  colorInput.value = "#2B6FF0";
  categoryInput.value = "Custom";
  isTransferInput.value = false;
  showEditor.value = true;
}
function openEdit(t: Tag): void {
  editing.value = t;
  idInput.value = String(t.id);
  nameInput.value = t.name;
  colorInput.value = t.color;
  categoryInput.value = t.category;
  isTransferInput.value = t.is_transfer;
  showEditor.value = true;
}

function readTagId(required: boolean): number | null {
  const raw = idInput.value.trim();
  if (!raw) {
    if (required) throw new Error("ID is required");
    return null;
  }
  const id = Number(raw);
  if (!Number.isInteger(id) || id < 0) {
    throw new Error("ID must be a non-negative whole number");
  }
  return id;
}

async function save(): Promise<void> {
  const name = nameInput.value.trim();
  if (!name) {
    debugLog("WARN", "validation", "tag_form_rejected", { reason: "name_missing" });
    notify($q,{ type: "negative", message: "Name is required" });
    return;
  }
  const category = (categoryInput.value || "Custom").trim() || "Custom";
  let tagId: number | null = null;
  if (modifiableTagIds.value) {
    try {
      tagId = readTagId(Boolean(editing.value));
    } catch (e) {
      debugLog("WARN", "validation", "tag_form_rejected", { reason: "id_invalid" });
      notify($q,{ type: "negative", message: errorMessage(e) });
      return;
    }
  }
  try {
    const payload = {
      id: tagId,
      name,
      color: colorInput.value,
      category,
      is_transfer: isTransferInput.value,
    };
    if (editing.value) {
      await api.updateTag(editing.value.id, payload);
    } else {
      await api.createTag(payload);
    }
    invalidate(); // tag edits change how expenses roll up
    showEditor.value = false;
    load();
  } catch (e) {
    notify($q,{ type: "negative", message: errorMessage(e) });
  }
}

function addNewCategory(): void {
  if (addCategory(newCategory.value)) {
    newCategory.value = "";
    debugLog("INFO", "tags", "category_created", {
      category_count: availableCategories.value.length,
    });
  } else if (newCategory.value.trim()) {
    debugLog("WARN", "validation", "category_create_rejected", { reason: "duplicate" });
    notify($q,{ type: "warning", message: "Category already exists" });
  }
}

function categoryNameExists(name: string, except: string): boolean {
  const lower = name.toLowerCase();
  return availableCategories.value.some((c) => c !== except && c.toLowerCase() === lower);
}

function promptRenameCategory(cat: string): void {
  $q.dialog({
    title: "Rename category",
    message: `Rename "${cat}" and move its tags to the new category name.`,
    prompt: { model: cat, type: "text" },
    cancel: true,
    ok: { label: "Rename", color: "primary" },
  }).onOk((value: string) => {
    void applyCategoryRename(cat, value);
  });
}

async function applyCategoryRename(cat: string, raw: string): Promise<void> {
  const next = String(raw ?? "").trim();
  if (!next) {
    debugLog("WARN", "validation", "category_rename_rejected", { reason: "name_missing" });
    notify($q,{ type: "negative", message: "Category name is required" });
    return;
  }
  if (next === cat) return;
  if (categoryNameExists(next, cat)) {
    debugLog("WARN", "validation", "category_rename_rejected", { reason: "duplicate" });
    notify($q,{ type: "warning", message: "Category already exists" });
    return;
  }

  const affected = tags.value.filter((t) => t.category === cat);
  let updated = 0;
  try {
    for (const t of affected) {
      await api.updateTag(t.id, { ...t, category: next });
      updated += 1;
    }
    if (!renameStoredCategory(cat, next)) {
      throw new Error("Category already exists");
    }
    if (categoryInput.value === cat) categoryInput.value = next;
    if (affected.length) invalidate();
    await load();
    notify($q,{ type: "positive", message: `Renamed "${cat}" to "${next}"` });
    debugLog("INFO", "tags", "category_rename_completed", {
      affected_tags: affected.length,
      updated_tags: updated,
    });
  } catch (e) {
    notify($q,{ type: "negative", message: errorMessage(e) });
    debugLog("ERROR", "tags", "category_rename_partial", {
      affected_tags: affected.length,
      updated_tags: updated,
      error_kind: debugErrorKind(e),
    });
  }
}

// Deleting a category moves its tags to "Custom" so none are orphaned.
function deleteCategory(cat: string): void {
  const affected = tags.value.filter((t) => t.category === cat);
  $q.dialog({
    title: "Delete category",
    message: affected.length
      ? `Move ${affected.length} tag(s) from "${cat}" to "Custom", then remove the category?`
      : `Remove the "${cat}" category?`,
    cancel: true,
    ok: { label: "Delete", color: "negative" },
  }).onOk(async () => {
    let updated = 0;
    try {
      for (const t of affected) {
        await api.updateTag(t.id, { ...t, category: "Custom" });
        updated += 1;
      }
      removeCategory(cat);
      if (affected.length) {
        invalidate();
        await load();
      }
      notify($q,{ type: "positive", message: `Removed "${cat}"` });
      debugLog("INFO", "tags", "category_remove_completed", {
        affected_tags: affected.length,
        updated_tags: updated,
      });
    } catch (e) {
      notify($q,{ type: "negative", message: errorMessage(e) });
      debugLog("ERROR", "tags", "category_remove_partial", {
        affected_tags: affected.length,
        updated_tags: updated,
        error_kind: debugErrorKind(e),
      });
    }
  });
}

function confirmDelete(t: Tag): void {
  $q.dialog({
    title: "Delete tag",
    message: `Delete "${t.name}"? It will be removed from all expenses.`,
    cancel: true,
    ok: { label: "Delete", color: "negative" },
  }).onOk(async () => {
    try {
      await api.deleteTag(t.id);
      invalidate();
      load();
    } catch (e) {
      notify($q,{ type: "negative", message: errorMessage(e) });
    }
  });
}

onMounted(load);
</script>

<template>
  <q-page class="q-pa-md">
    <div class="row items-center q-mb-md">
      <div class="text-h5">Tags</div>
      <q-space />
      <q-btn flat round icon="category" aria-label="Manage categories" @click="showCategoryManager = true">
        <q-tooltip>Manage categories</q-tooltip>
      </q-btn>
      <q-btn round color="primary" icon="add" class="q-ml-sm" @click="openNew" />
    </div>

    <div v-for="[cat, catTags] in grouped" :key="cat" class="q-mb-md">
      <div class="tag-cat-label">{{ cat }}</div>
      <q-list class="card" separator>
        <q-item v-for="t in catTags" :key="t.id">
          <q-item-section avatar>
            <div class="tag-dot" :style="{ backgroundColor: t.color }" />
          </q-item-section>
          <q-item-section>
            <q-item-label>
              {{ t.name }}
              <q-icon v-if="t.is_transfer" name="swap_horiz" size="15px" class="transfer-mark">
                <q-tooltip>Transfer — excluded from spending</q-tooltip>
              </q-icon>
            </q-item-label>
            <q-item-label v-if="modifiableTagIds" caption>ID: {{ t.id }}</q-item-label>
          </q-item-section>
          <q-item-section side>
            <div class="row items-center">
              <q-btn flat round dense icon="edit" @click="openEdit(t)" />
              <q-btn flat round dense icon="delete" color="negative" @click="confirmDelete(t)" />
            </div>
          </q-item-section>
        </q-item>
      </q-list>
    </div>

    <q-dialog v-model="showEditor">
      <q-card style="min-width: 320px">
        <q-card-section class="text-h6">{{ editing ? "Edit Tag" : "New Tag" }}</q-card-section>
        <q-card-section class="q-pt-none">
          <q-input
            v-if="modifiableTagIds"
            v-model="idInput"
            label="ID"
            type="number"
            inputmode="numeric"
            outlined
            dense
            class="q-mb-md"
          />

          <q-input v-model="nameInput" label="Name" outlined dense autofocus @keyup.enter="save" />

          <div class="q-mt-md">
            <ChipPicker
              v-model="categoryModel"
              :options="categoryOptions"
              label="Category"
              placeholder="Search or add a category…"
              :clearable="false"
              creatable
              @create="pickOrCreateCategory"
            />
          </div>

          <div class="metric-label q-mt-md q-mb-sm">Color</div>
          <div class="row items-center q-gutter-sm">
            <div
              v-for="c in palette"
              :key="c"
              class="color-swatch"
              :style="{ backgroundColor: c, outline: colorInput.toUpperCase() === c ? '2px solid #1c1c1e' : 'none' }"
              @click="colorInput = c"
            />
            <div
              class="color-swatch color-custom"
              :style="{ backgroundColor: colorInput }"
              @click="colorSheet = true"
            >
              <q-icon name="colorize" size="16px" color="white" />
            </div>
          </div>
          <div class="text-caption text-grey-6 q-mt-xs">{{ colorInput }}</div>

          <BottomSheet v-model="colorSheet" title="Custom color">
            <div class="color-sheet">
              <q-color v-model="colorInput" format-model="hex" no-header default-view="spectrum" class="color-picker" />
              <div class="row justify-end q-mt-sm q-px-sm">
                <q-btn unelevated no-caps color="primary" label="Done" @click="colorSheet = false" />
              </div>
            </div>
          </BottomSheet>

          <q-item tag="label" class="transfer-row q-mt-md q-px-none">
            <q-item-section>
              <q-item-label>Transfer (not an expense)</q-item-label>
              <q-item-label caption>
                Excludes tagged transactions from spending metrics — e.g. Savings, moving money to yourself.
              </q-item-label>
            </q-item-section>
            <q-item-section side>
              <q-toggle v-model="isTransferInput" />
            </q-item-section>
          </q-item>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="Cancel" />
          <q-btn unelevated color="primary" label="Save" @click="save" />
        </q-card-actions>
      </q-card>
    </q-dialog>

    <q-dialog v-model="showCategoryManager">
      <q-card style="min-width: 320px">
        <q-card-section class="row items-center q-pb-none">
          <div class="text-h6">Categories</div>
          <q-space />
          <q-btn v-close-popup flat round dense icon="close" />
        </q-card-section>
        <q-card-section>
          <div class="row q-gutter-sm items-center q-mb-sm">
            <q-input
              v-model="newCategory"
              class="col"
              dense
              outlined
              label="New category"
              @keyup.enter="addNewCategory"
            />
            <q-btn
              unelevated
              color="primary"
              icon="add"
              :disable="!newCategory.trim()"
              @click="addNewCategory"
            />
          </div>
          <q-list bordered separator class="cat-list">
            <q-item v-for="cat in availableCategories" :key="cat">
              <q-item-section>{{ cat }}</q-item-section>
              <q-item-section side>
                <div class="row items-center">
                  <q-btn flat round dense icon="edit" aria-label="Rename category" @click="promptRenameCategory(cat)" />
                  <q-btn flat round dense icon="delete" color="negative" aria-label="Delete category" @click="deleteCategory(cat)" />
                </div>
              </q-item-section>
            </q-item>
          </q-list>
        </q-card-section>
      </q-card>
    </q-dialog>
  </q-page>
</template>

<style scoped>
.tag-cat-label {
  font-size: 11px;
  font-weight: 600;
  color: #8e8e93;
  margin: 0 0 6px 4px;
  text-transform: uppercase;
  letter-spacing: 0.4px;
}
.tag-dot {
  width: 16px;
  height: 16px;
  border-radius: 50%;
}
.transfer-mark {
  color: #5856d6;
  vertical-align: middle;
  margin-left: 2px;
}
.cat-list {
  max-height: 50vh;
  overflow: auto;
}
.color-swatch {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  cursor: pointer;
  outline-offset: 2px;
}
.color-custom {
  display: flex;
  align-items: center;
  justify-content: center;
  border: 2px dashed rgba(255, 255, 255, 0.7);
  box-shadow: 0 0 0 1px rgba(0, 0, 0, 0.15);
}
.color-sheet {
  display: flex;
  flex-direction: column;
  align-items: center;
}
.color-picker {
  width: 100%;
  max-width: 340px;
  box-shadow: none;
}
</style>
