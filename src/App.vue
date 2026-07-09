<script setup lang="ts">
import { computed } from "vue";
import { useRoute } from "vue-router";

const route = useRoute();

// Focused views (forms, drill-down breakdowns) hide the bottom tab bar and get
// a Back button in their own header instead.
const isForm = computed(
  () =>
    route.path === "/add" ||
    route.path.startsWith("/expense/") ||
    route.path === "/smart-insights" ||
    route.path.startsWith("/insight/") ||
    route.path.startsWith("/metrics/") ||
    route.path.startsWith("/history/")
);

// Keep the extended-metric page mounted while switching its internal tabs; the
// horizontal tab strip then preserves its scroll position instead of jumping.
const routeViewKey = computed(() => (route.path.startsWith("/metrics/") ? "/metrics" : route.path));
</script>

<template>
  <q-layout view="hHh lpR fFf">
    <q-page-container>
      <!-- key on path forces a fresh component between /add and /expense/:id/edit,
           so editing then tapping Add never leaves you stuck in Update mode. -->
      <router-view :key="routeViewKey" />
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
