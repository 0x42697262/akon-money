<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
import { useQuasar } from "quasar";
import { api, type Tag } from "../lib/api";
import { modifiableTagIds } from "../lib/settings";

const $q = useQuasar();
const tags = ref<Tag[]>([]);
const showEditor = ref(false);
const editing = ref<Tag | null>(null);
const idInput = ref("");
const nameInput = ref("");
const colorInput = ref("#2B6FF0");
const categoryInput = ref("Custom");
const categoryOptions = ref<string[]>([]);

const palette = [
  "#FF9500", "#30B0C7", "#AF52DE", "#34C759", "#FF3B30",
  "#5856D6", "#A2845E", "#FF2D55", "#8E8E93", "#2B6FF0",
];

// The categories the seed data ships with; users can also type their own.
const CATEGORY_ORDER = [
  "Food", "Bills", "Shopping", "Investment", "Health", "Banking", "Giving", "Other", "Custom",
];

function allCategories(): string[] {
  const set = new Set<string>(CATEGORY_ORDER);
  for (const t of tags.value) set.add(t.category);
  return [...set];
}

function filterCategories(val: string, update: (fn: () => void) => void): void {
  update(() => {
    const needle = val.toLowerCase();
    categoryOptions.value = allCategories().filter((c) =>
      c.toLowerCase().includes(needle)
    );
  });
}

// Tags grouped under their category header, ordered like the tag picker.
const grouped = computed<[string, Tag[]][]>(() => {
  const groups: Record<string, Tag[]> = {};
  for (const t of tags.value) (groups[t.category] ??= []).push(t);
  return Object.entries(groups).sort((a, b) => {
    const ia = CATEGORY_ORDER.indexOf(a[0]);
    const ib = CATEGORY_ORDER.indexOf(b[0]);
    return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib);
  });
});

async function load(): Promise<void> {
  try {
    tags.value = await api.listTags();
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  }
}

function openNew(): void {
  editing.value = null;
  idInput.value = "";
  nameInput.value = "";
  colorInput.value = "#2B6FF0";
  categoryInput.value = "Custom";
  showEditor.value = true;
}
function openEdit(t: Tag): void {
  editing.value = t;
  idInput.value = String(t.id);
  nameInput.value = t.name;
  colorInput.value = t.color;
  categoryInput.value = t.category;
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
    $q.notify({ type: "negative", message: "Name is required" });
    return;
  }
  const category = (categoryInput.value || "Custom").trim() || "Custom";
  let tagId: number | null = null;
  if (modifiableTagIds.value) {
    try {
      tagId = readTagId(Boolean(editing.value));
    } catch (e) {
      $q.notify({ type: "negative", message: String(e) });
      return;
    }
  }
  try {
    if (editing.value) {
      if (tagId !== null && tagId !== editing.value.id) {
        await api.updateTagWithId(editing.value.id, tagId, name, colorInput.value, category);
      } else {
        await api.updateTag(editing.value.id, name, colorInput.value, category);
      }
    } else if (tagId !== null) {
      await api.createTagWithId(tagId, name, colorInput.value, category);
    } else {
      await api.createTag(name, colorInput.value, category);
    }
    showEditor.value = false;
    load();
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  }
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
      load();
    } catch (e) {
      $q.notify({ type: "negative", message: String(e) });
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
      <q-btn round color="primary" icon="add" @click="openNew" />
    </div>

    <div v-for="[cat, catTags] in grouped" :key="cat" class="q-mb-md">
      <div class="tag-cat-label">{{ cat }}</div>
      <q-list class="card" separator>
        <q-item v-for="t in catTags" :key="t.id">
          <q-item-section avatar>
            <div class="tag-dot" :style="{ backgroundColor: t.color }" />
          </q-item-section>
          <q-item-section>
            <q-item-label>{{ t.name }}</q-item-label>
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

          <q-select
            v-model="categoryInput"
            :options="categoryOptions"
            label="Category"
            outlined
            dense
            class="q-mt-md"
            use-input
            fill-input
            hide-selected
            input-debounce="0"
            new-value-mode="add-unique"
            @filter="filterCategories"
          />

          <div class="metric-label q-mt-md q-mb-sm">Color</div>
          <div class="row items-center q-gutter-sm">
            <div
              v-for="c in palette"
              :key="c"
              class="color-swatch"
              :style="{ backgroundColor: c, outline: colorInput.toUpperCase() === c ? '2px solid #1c1c1e' : 'none' }"
              @click="colorInput = c"
            />
            <div class="color-swatch color-custom" :style="{ backgroundColor: colorInput }">
              <q-icon name="colorize" size="16px" color="white" />
              <q-popup-proxy>
                <q-color v-model="colorInput" format-model="hex" no-header default-view="spectrum" />
              </q-popup-proxy>
            </div>
          </div>
          <div class="text-caption text-grey-6 q-mt-xs">{{ colorInput }}</div>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="Cancel" />
          <q-btn unelevated color="primary" label="Save" @click="save" />
        </q-card-actions>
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
</style>
