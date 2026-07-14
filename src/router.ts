import {
  createRouter,
  createWebHashHistory,
  isNavigationFailure,
  NavigationFailureType,
} from "vue-router";
import { debugErrorKind, debugLog, type DebugFields } from "./lib/debug-log";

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
    { path: "/dashboard", name: "dashboard", component: () => import("./pages/Dashboard.vue") },
    { path: "/add", name: "add-expense", component: () => import("./pages/AddExpense.vue") },
    { path: "/history", name: "history", component: () => import("./pages/History.vue") },
    // Drill into one month: weeks → days → a day's transactions.
    { path: "/history/:month", name: "history-month", component: () => import("./pages/HistoryMonth.vue") },
    { path: "/tags", name: "tags", component: () => import("./pages/Tags.vue") },
    { path: "/settings", name: "settings", component: () => import("./pages/Settings.vue") },
    { path: "/smart-insights", name: "smart-insights", component: () => import("./pages/SmartInsights.vue") },
    // Dashboard drill-downs (tier/days/transactions/category breakdowns).
    { path: "/insight/:kind", name: "insight", component: () => import("./pages/insight/InsightPage.vue") },
    // Extended metric pages: anomaly feeds, forecasts, scenarios, and drilldowns.
    { path: "/metrics/:kind", name: "metrics", component: () => import("./pages/metrics/MetricsPage.vue") },
    {
      path: "/expense/:id/edit",
      name: "edit-expense",
      component: () => import("./pages/AddExpense.vue"),
      props: true,
    },
  ],
});

const handledRouterErrors = new WeakSet<object>();

export function isHandledRouterError(error: unknown): boolean {
  return typeof error === "object" && error !== null && handledRouterErrors.has(error);
}

function safeDate(value: unknown): string | undefined {
  const date = String(value ?? "");
  return /^\d{4}-\d{2}(?:-\d{2})?$/.test(date) ? date : undefined;
}

router.afterEach((to, _from, failure) => {
  if (failure && isNavigationFailure(failure, NavigationFailureType.duplicated)) return;
  const fields: DebugFields = { route: String(to.name ?? "unknown") };
  if (to.name === "history-month") fields.month = safeDate(to.params.month);
  if (to.name === "insight" || to.name === "metrics") {
    fields.kind = String(to.params.kind ?? "").replace(/[^a-z0-9-]/gi, "").slice(0, 32);
    fields.from = safeDate(to.query.from);
    fields.to = safeDate(to.query.to);
  }
  if (to.name === "edit-expense") {
    const id = Number(to.params.id);
    fields.expense_id = Number.isInteger(id) ? id : undefined;
  }
  const expectedRejection =
    failure &&
    (isNavigationFailure(failure, NavigationFailureType.aborted) ||
      isNavigationFailure(failure, NavigationFailureType.cancelled));
  debugLog(failure && !expectedRejection ? "WARN" : "DEBUG", "navigation", failure ? "navigation_rejected" : "navigation_completed", {
    ...fields,
    outcome: failure ? "rejected" : "ok",
  });
});

router.onError((error, to) => {
  if (typeof error === "object" && error !== null) handledRouterErrors.add(error);
  debugLog("ERROR", "navigation", "navigation_failed", {
    route: String(to.name ?? "unknown"),
    error_kind: debugErrorKind(error),
  });
});
