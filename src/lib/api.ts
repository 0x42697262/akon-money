// Typed wrappers around the Rust Tauri commands. Field names are snake_case to
// match the serde structs in crates/store.
import { invoke } from "@tauri-apps/api/core";

export interface Tag {
  id: number;
  name: string;
  color: string;
  category: string;
  /** Transfer tag (e.g. Savings): tagged transactions are excluded from spending. */
  is_transfer: boolean;
}

/**
 * Tag payload for create/update. On create, `id` requests a specific id
 * (omit for auto-assign); on update, `id` renumbers the tag (omit to keep).
 */
export interface NewTag {
  id?: number | null;
  name: string;
  color: string;
  category: string;
  is_transfer: boolean;
}

export interface ExpenseRecord {
  id: number;
  amount_minor: number;
  currency_code: string;
  currency_exponent: number;
  notes: string;
  spent_at: string;
  created_at: string;
  updated_at: string;
  tags: Tag[];
  amount_display: string;
}

export interface NewExpense {
  amount_minor: number;
  notes?: string;
  spent_at: string;
  tag_ids?: number[];
}

export type Sort = "newest" | "oldest" | "highest_amount" | "lowest_amount";

export interface ExpenseQuery {
  search?: string | null;
  tag_ids?: number[] | null;
  /** Tags to exclude: rows carrying any of these are dropped (tri-state filter). */
  exclude_tag_ids?: number[] | null;
  from?: string | null;
  to?: string | null;
  sort: Sort;
  page: number;
  page_size: number;
}

export interface Page<T> {
  items: T[];
  total: number;
  page: number;
  page_size: number;
}

export interface DbStats {
  size_bytes: number;
  expense_count: number;
  tag_count: number;
}

export interface LogInfo {
  size_bytes: number;
  entries: number;
  /** Whether debug logging is currently on. */
  enabled: boolean;
}

/** Severity levels used in the debug log. */
export interface AppStateEntry {
  key: string;
  version: number;
  value: string;
  updated_at: string;
}

export type LogLevel = "DEBUG" | "INFO" | "WARN" | "ERROR";

export type CsvColumnKey =
  | "id"
  | "amount_display"
  | "amount_minor"
  | "currency_code"
  | "currency_exponent"
  | "notes"
  | "spent_at"
  | "tags";

export interface CsvColumnConfig {
  key: CsvColumnKey;
  header: string;
  tags_as_ids: boolean;
  amount_minor_divided: boolean;
  spent_at_date_only: boolean;
}

export const api = {
  createExpense: (expense: NewExpense) =>
    invoke<ExpenseRecord>("create_expense", { expense }),
  updateExpense: (id: number, expense: NewExpense) =>
    invoke<ExpenseRecord>("update_expense", { id, expense }),
  deleteExpense: (id: number) => invoke<void>("delete_expense", { id }),
  getExpense: (id: number) => invoke<ExpenseRecord>("get_expense", { id }),
  listExpenses: (query: ExpenseQuery) =>
    invoke<Page<ExpenseRecord>>("list_expenses", {
      query: {
        ...query,
        tag_ids: query.tag_ids ?? [],
        exclude_tag_ids: query.exclude_tag_ids ?? [],
      },
    }),
  // Fetch the entire expense history for client-side analytics. The backend
  // clamps page_size to 200, so page through until everything is collected.
  allExpenses: async (): Promise<ExpenseRecord[]> => {
    const page_size = 200;
    const q = { tag_ids: [], sort: "oldest" as Sort, page: 0, page_size };
    const first = await api.listExpenses(q);
    const out = [...first.items];
    const pages = Math.ceil(first.total / page_size);
    for (let page = 1; page < pages; page++) {
      const res = await api.listExpenses({ ...q, page });
      out.push(...res.items);
    }
    return out;
  },

  listTags: () => invoke<Tag[]>("list_tags"),
  createTag: (tag: NewTag) => invoke<Tag>("create_tag", { tag }),
  updateTag: (id: number, tag: NewTag) => invoke<Tag>("update_tag", { id, tag }),
  deleteTag: (id: number) => invoke<void>("delete_tag", { id }),
  mostUsedTags: (limit: number) => invoke<Tag[]>("most_used_tags", { limit }),

  dbStats: () => invoke<DbStats>("db_stats"),
  putAppState: (key: string, value: string) =>
    invoke<AppStateEntry>("put_app_state", { key, value }),
  listAppState: () => invoke<AppStateEntry[]>("list_app_state"),
  logInfo: () => invoke<LogInfo>("log_info"),
  setDebugLogging: (enabled: boolean) =>
    invoke<void>("set_debug_logging", { enabled }),
  logContent: () => invoke<string>("log_content"),
  clearLog: () => invoke<void>("clear_log"),
  logEvent: (level: LogLevel, service: string, message: string) =>
    invoke<void>("log_event", { level, service, message }),
  exportLog: (dest: string) => invoke<void>("export_log", { dest }),

  csvExportColumns: () => invoke<CsvColumnConfig[]>("csv_export_columns"),
  exportCsvSize: (columns: CsvColumnConfig[]) =>
    invoke<number>("export_csv_size", { columns }),
  exportCsv: (dest: string, columns: CsvColumnConfig[]) =>
    invoke<void>("export_csv", { dest, columns }),
  importCsvBytes: (bytes: number[]) => invoke<number>("import_csv_bytes", { bytes }),
  exportDb: (dest: string) => invoke<void>("export_db", { dest }),
  validateImportBytes: (bytes: number[]) =>
    invoke<void>("validate_import_bytes", { bytes }),
  importDbBytes: (bytes: number[]) => invoke<void>("import_db_bytes", { bytes }),
};
