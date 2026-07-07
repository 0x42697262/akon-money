<script setup lang="ts">
import { ref, onMounted } from "vue";
import { useQuasar } from "quasar";
import { api, type Tag } from "../lib/api";

const $q = useQuasar();
const tags = ref<Tag[]>([]);
const showEditor = ref(false);
const editing = ref<Tag | null>(null);
const nameInput = ref("");
const colorInput = ref("#2B6FF0");

const palette = [
  "#FF9500", "#30B0C7", "#AF52DE", "#34C759", "#FF3B30",
  "#5856D6", "#A2845E", "#FF2D55", "#8E8E93", "#2B6FF0",
];

async function load(): Promise<void> {
  try {
    tags.value = await api.listTags();
  } catch (e) {
    $q.notify({ type: "negative", message: String(e) });
  }
}

function openNew(): void {
  editing.value = null;
  nameInput.value = "";
  colorInput.value = "#2B6FF0";
  showEditor.value = true;
}
function openEdit(t: Tag): void {
  editing.value = t;
  nameInput.value = t.name;
  colorInput.value = t.color;
  showEditor.value = true;
}

async function save(): Promise<void> {
  const name = nameInput.value.trim();
  if (!name) {
    $q.notify({ type: "negative", message: "Name is required" });
    return;
  }
  try {
    if (editing.value) {
      await api.updateTag(editing.value.id, name, colorInput.value);
    } else {
      await api.createTag(name, colorInput.value);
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

    <q-list class="card" separator>
      <q-item v-for="t in tags" :key="t.id">
        <q-item-section avatar>
          <div class="tag-dot" :style="{ backgroundColor: t.color }" />
        </q-item-section>
        <q-item-section>{{ t.name }}</q-item-section>
        <q-item-section side>
          <div class="row items-center">
            <q-btn flat round dense icon="edit" @click="openEdit(t)" />
            <q-btn flat round dense icon="delete" color="negative" @click="confirmDelete(t)" />
          </div>
        </q-item-section>
      </q-item>
    </q-list>

    <q-dialog v-model="showEditor">
      <q-card style="min-width: 300px">
        <q-card-section class="text-h6">{{ editing ? "Edit Tag" : "New Tag" }}</q-card-section>
        <q-card-section class="q-pt-none">
          <q-input v-model="nameInput" label="Name" outlined dense autofocus @keyup.enter="save" />
          <div class="metric-label q-mt-md q-mb-sm">Color</div>
          <div class="row q-gutter-sm">
            <div
              v-for="c in palette"
              :key="c"
              class="color-swatch"
              :style="{ backgroundColor: c, outline: colorInput === c ? '2px solid #1c1c1e' : 'none' }"
              @click="colorInput = c"
            />
          </div>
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
</style>
