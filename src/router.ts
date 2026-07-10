import { createRouter, createWebHashHistory } from "vue-router";

// Hash history: Tauri serves the app from a static bundle, so there's no server
// to handle deep links — the hash keeps routing entirely client-side.
export const router = createRouter({
  history: createWebHashHistory(),
  // New screens open at the top; Back restores where you were.
  scrollBehavior(_to, _from, savedPosition) {
    return savedPosition ?? { top: 0 };
  },
  routes: [
    { path: "/", redirect: "/dashboard" },
    { path: "/dashboard", component: () => import("./pages/Dashboard.vue") },
    { path: "/add", component: () => import("./pages/AddExpense.vue") },
    { path: "/history", component: () => import("./pages/History.vue") },
    // Drill into one month: weeks → days → a day's transactions.
    { path: "/history/:month", component: () => import("./pages/HistoryMonth.vue") },
    { path: "/tags", component: () => import("./pages/Tags.vue") },
    { path: "/settings", component: () => import("./pages/Settings.vue") },
    { path: "/smart-insights", component: () => import("./pages/SmartInsights.vue") },
    // Dashboard drill-downs (tier/days/transactions/category breakdowns).
    { path: "/insight/:kind", component: () => import("./pages/insight/InsightPage.vue") },
    // Extended metric pages: anomaly feeds, forecasts, scenarios, and drilldowns.
    { path: "/metrics/:kind", component: () => import("./pages/metrics/MetricsPage.vue") },
    {
      path: "/expense/:id/edit",
      component: () => import("./pages/AddExpense.vue"),
      props: true,
    },
  ],
});
