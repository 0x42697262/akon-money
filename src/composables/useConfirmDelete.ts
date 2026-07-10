// The delete-expense confirmation flow shared by History and HistoryMonth:
// confirm dialog → delete → invalidate the shared history → toast → page-
// specific follow-up (repagination, drill collapse, …).

import { useQuasar } from "quasar";
import { api, type ExpenseRecord } from "../lib/api";
import { errorMessage } from "../lib/errors";
import { notify } from "../lib/notify";
import { useExpensesStore } from "../stores/expenses";

export function useConfirmDelete(
  onDeleted: () => void | Promise<void>
): (e: ExpenseRecord) => void {
  const $q = useQuasar();
  const { invalidate } = useExpensesStore();

  return function confirmDelete(e: ExpenseRecord): void {
    $q.dialog({
      title: "Delete expense",
      message: `Delete this ${e.amount_display} expense? This can't be undone.`,
      cancel: true,
      ok: { label: "Delete", color: "negative" },
    }).onOk(async () => {
      try {
        await api.deleteExpense(e.id);
        invalidate();
        notify($q, { type: "positive", message: "Deleted" });
        await onDeleted();
      } catch (err) {
        notify($q, { type: "negative", message: errorMessage(err) });
      }
    });
  };
}
