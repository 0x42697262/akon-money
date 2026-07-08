<script setup lang="ts">
import { computed } from "vue";
import { useRoute, useRouter } from "vue-router";
import logoUrl from "./assets/logo.svg";

const route = useRoute();
const router = useRouter();

// The add / edit expense screen is a focused "form" view: the bottom tab bar is
// hidden and the header shows a Back button instead of the logo.
const isForm = computed(
  () => route.path === "/add" || route.path.startsWith("/expense/")
);

function goBack(): void {
  if (window.history.length > 1) router.back();
  else router.push("/history");
}
</script>

<template>
  <q-layout view="hHh lpR fFf">
    <q-header class="app-header text-white">
      <q-toolbar>
        <q-btn
          v-if="isForm"
          flat
          round
          dense
          icon="arrow_back"
          aria-label="Back"
          class="q-mr-sm"
          @click="goBack"
        />
        <img v-else :src="logoUrl" alt="Akon Money" class="app-logo" />
        <q-toolbar-title class="app-title">Akon Money</q-toolbar-title>
      </q-toolbar>
    </q-header>

    <q-page-container>
      <!-- key on path forces a fresh component between /add and /expense/:id/edit,
           so editing then tapping Add never leaves you stuck in Update mode. -->
      <router-view :key="$route.path" />
    </q-page-container>

    <q-footer v-if="!isForm" class="app-tabbar">
      <nav class="tabbar">
        <router-link to="/dashboard" class="tab" active-class="tab-active">
          <q-icon name="pie_chart" />
          <span>Dashboard</span>
        </router-link>
        <router-link to="/history" class="tab" active-class="tab-active">
          <q-icon name="receipt_long" />
          <span>History</span>
        </router-link>
        <div class="tab tab-center">
          <q-btn
            round
            color="primary"
            icon="add"
            size="lg"
            class="fab-btn"
            to="/add"
            aria-label="Add expense"
          />
        </div>
        <router-link to="/tags" class="tab" active-class="tab-active">
          <q-icon name="sell" />
          <span>Tags</span>
        </router-link>
        <router-link to="/settings" class="tab" active-class="tab-active">
          <q-icon name="settings" />
          <span>Settings</span>
        </router-link>
      </nav>
    </q-footer>
  </q-layout>
</template>

<style scoped>
.tabbar {
  display: flex;
  align-items: center;
  justify-content: space-around;
  height: 58px;
}
.tab {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  text-decoration: none;
  color: #8e8e93;
  font-size: 10px;
}
.tab :deep(.q-icon) {
  font-size: 22px;
}
.tab-active {
  color: #2b6ff0;
}
.tab-center {
  position: relative;
}
.fab-btn {
  margin-top: -26px;
  box-shadow: 0 6px 16px rgba(43, 111, 240, 0.45);
}
</style>
