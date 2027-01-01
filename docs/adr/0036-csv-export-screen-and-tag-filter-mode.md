# 0036. A CSV export screen with filters, presets and Share, and one tag picker with a filter mode

- Status: accepted (built for 0.13.0)
- Recorded from: the owner's decisions 51, 59 and 60 and the approved mockups
  `docs/planning/tag-picker/interactive.html` (v2) and `docs/planning/csv-export/interactive.html`
  (layout A)

## Context

CSV export was a dialog (`CsvExportDialog`): a stacked list of thirteen columns, each with a
checkbox, a header text field, up and down arrows and, for three columns, a switch. It always
exported every expense and showed only the file size. To send one month's groceries to a
spreadsheet the owner exported everything and filtered in the spreadsheet.

The History filter had its own tag chips: five quick tags, an "All N" expander and a tap cycle
(only these, hide these, off), apart from the searchable tag picker the editor, Scan and the bulk
tag actions use (ADR 0012, ADR 0014). The owner wants one picker everywhere (decision 51), with the
third state only where it filters.

## Decision

- **One picker, two modes** (`:ui:core` `components/tagpicker`): `TagPickMode.Pick` is the editor's
  ○/✓ picker, unchanged for the editor, Scan, bulk add and remove, and the reports.
  `TagPickMode.Filter` cycles a row ○ off → ✓ only these (primary) → ✕ hide these (error) → off,
  shows the legend "Tap a tag: ✓ only these → ✕ hide these → off", and shows the hidden tags as red
  chips with the name struck through. `TagPickerState` gains `excluded`, `cycle` and `filterState`;
  `SavedTagPicker` is unchanged, so no saved picker bytes change.
- **One tag field** (`TagField`): icon chips and "＋ Choose tags"; ✕ on a chip turns that tag off;
  empty, it reads "All tags" (filters) or "No tags"; in a filter with chips it adds "Blue ✓ = only
  these · Red ✕ = hide these". The History filter and CSV export use it; the editor keeps its own.
- **History filter**: the field and the picker replace the quick chips and "All N". The filter's
  saved state is unchanged: `HistoryFilter` (serial version 3) keeps `includeTagIds` and
  `excludeTagIds` in the `SavedStateHandle` key `filter`; there is no `app_state` key for it. A
  test loads bytes frozen from the class before this change.
- **CSV export is a screen** (`Route.CsvExport`, `:ui:feature:backup` `csv/`), layout A: preset
  chips, date range, tags, currency, a preview, a Columns row and a Format row that open sheets,
  "Save as preset", and a bottom bar with **Share** and **Save N rows · size**.
  - Presets: Spreadsheet (date, note, amount, currency, tags; amounts as 1234.50; date only),
    Re-importable (every column import reads, in minor units with full timestamps), Main currency
    only (date, note, tags, main amount), the saved ones, and Custom. Any change to a column or the
    format makes the choice Custom.
  - Filters: This month, Last month, This year, All time, or Custom… (a date range picker); tags in
    filter mode (any of the ✓ tags, none of the ✕ tags); the currency (All plus the currencies in
    use, shown when more than one is in use).
  - Columns sheet: check, drag ≡ to reorder (or ⋮ Move up / Move down, also offered to screen
    readers as custom actions), ✎ to rename; Format sheet: amounts as 1234.50 (both the amount and
    the main amount), date only, tag numbers instead of names (today's per-column option, kept), and
    the separator (comma, semicolon or tab).
  - In filter mode each picker row and each chip announces its state ("Only these", "Hidden",
    "Not selected") as its `stateDescription`; both screens run the picker's own `cycle` and
    `remove` rules.
- **Rust computes the export** (`store::read::csv_export`): `CsvExportFilter` (inclusive local dates
  in the device zone, included and excluded tag ids, a currency code) and `CsvSeparator`;
  `filtered_csv_bytes` writes the file and `summary` returns the preview (the header and the first
  three rows exactly as the file has them, joined by `\n`), the row count, the exact file size and
  the currencies in use (most used first). With any date bound, a row that needs a date is left out;
  without one it is kept, as before. A field holding the separator is quoted. FFI:
  `export_csv_filtered`, `csv_export_summary`. The unfiltered comma export is byte-identical to the
  old one: goldens of the synthetic database pin it.
- **The main amount can be divided** (round 2): an additive column flag `main_amount_divided`
  (`#[serde(default)]`, off by default, so old configurations and their output do not change)
  writes `main_amount_minor` divided by the main currency's exponent under the default header
  `main_amount`. Import reads a `main_amount` column as a decimal in the row's main currency (a
  decimal under `main_amount_minor` is still refused). "Amounts as 1234.50" sets both flags. The
  Columns sheet shows the default header the core writes for each column's flags
  (`default_csv_headers`), so a divided main amount reads `main_amount` (round 3).
- **Negative rows import back** (round 3): a main-currency row with a minus sign on its amount (a
  row kept negative by a restore of an old backup, which CSV export writes as `-5` or `-0.05`)
  imports with both amounts negative; its main amount must carry the same sign. A negative
  foreign row is refused, and a zero amount is still refused as before.
- **Import reads every separator** (round 2): a separator whose split of the header line finds
  `amount_minor` wins; among those (or all, when none does) the one seen most often outside quotes,
  comma then semicolon then tab on a tie (round 3), so a Re-importable or
  Spreadsheet file in any separator imports again; Main currency only has no `amount_minor` and is
  not importable.
- **Saved presets** live in a new `app_state` key, `akon-money:csv-presets:v1`: a JSON array of
  `{"version":1,"name","columns":[{"key","header"}],"amounts_divided","date_only","tags_as_ids","separator"}`,
  the chosen columns in order, keys as the CSV header names, separators `comma`, `semicolon`,
  `tab`. It syncs as its exact string (no tag ids inside). A value that is not an array is ignored;
  a version 1 preset with a blank or repeated name, no columns, an unknown or repeated key, a
  non-boolean flag or an unknown separator is not shown, and unknown fields are ignored. Saving
  or deleting one preset reads the stored value in the same write and changes only the entries
  with that name, so a preset this version cannot read (a newer `version`, or a key it does not
  know) survives, and a save made before the list has loaded cannot overwrite it. There was no
  CSV column setting before: the dialog always started from the core's default columns.
- **Share** writes the file to `cacheDir/csv-share/` (the folder is emptied before each share and
  when the app starts, so at most the latest shared file stays, and only while the app runs) and opens the Android share sheet through a `FileProvider`
  (`${applicationId}.csv-share`, `FLAG_GRANT_READ_URI_PERMISSION`). No permission is added.

## Consequences

- The History filter sheet and the CSV screen share one picker and one field; their Roborazzi
  screenshots replace `s6-history-filter.png` and `t048-csv-dialog.png`.
- The core reads every expense for each preview; on the synthetic 2,169-row database that is one
  query and one render per change, the same work the old dialog did to show the size.
- The Backup screen's Export CSV row no longer shows the size of a full default export: it would
  not match what the screen exports (This month, Spreadsheet), and measuring it rendered every row.
- The Backup screen's **Export CSV…** row opens the screen; `BackupDialog.CsvExport`,
  `CsvColumnDraft` and the arrow and header-field rows are gone.
