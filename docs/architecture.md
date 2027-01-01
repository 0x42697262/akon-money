# Architecture

Akon Money is a local-only Android expense tracker: a Jetpack Compose UI in `apps/android/` on top of a
Rust core in `crates/` (SQLite via rusqlite), bridged by UniFFI. All data lives in one SQLite file
(`akon-money.db`, `DataConstants.DATABASE_FILE_NAME`); the only network call is the optional exchange
rate lookup.

## Module and pipeline map

| Stage | Code (paths) | What it does |
|---|---|---|
| Schema + migrations | `crates/store/src/db.rs` | `open` copies an existing older database to `<db>.pre-v<old version>.bak` (`VACUUM INTO`, newest copy only; no copy, no migration), sets WAL + foreign keys and calls `migrate`; `SCHEMA_VERSION = 8`; each of `MIGRATION_V1..V8` above `user_version` runs in its own `BEGIN IMMEDIATE` transaction with its own version bump; refuses a newer version; seeds starter tags. Restore candidates open through `open_without_backup`. |
| Device-zone dates | `crates/zone/src/lib.rs` | `DeviceZone::parse` reads the device zone ID (an IANA name, `Z` or `±HH:MM`) against the tz database bundled into the `.so` (jiff `TimeZoneDatabase::bundled()`, jiff-tzdb, IANA 2026f). `local_date` turns a stored `spent_at` into the device-zone calendar date: an instant (`…Z`, `…+08:00`, also with a space separator or without seconds) through the zone's rules at that instant, a bare `YYYY-MM-DD` as its own date, and any other text that starts with `YYYY-MM-DD` (an offset-less timestamp) as that date; anything else `None`. It is the only place a local date is computed: store and analytics use it, and every `ExpenseRecordOut` carries its result as `spent_on`, which Kotlin reads instead of parsing `spent_at`. `timed_local_hour` gives the local hour only of a value with a time of day (`None` for a bare date), which Impulse's heatmap uses to leave date-only rows out. |
| Rows that need a date | `crates/store/src/spent_at.rs` | `needs_date(spent_at, zone)`: true when `local_date` (UTC) reads no date, or a date whose year is outside 0000–9999 (the write rule; `+12026-07-08`, `-0001-01-01`, `9999-12-31T23:00:00-05:00`, any other text), or when the local date in `zone`, the device zone of the read, is outside 0000–9999 (`9999-12-31T23:59:59Z` in Asia/Manila, `0000-01-01T00:00:00Z` in America/New_York). Such a row stays in the table but every dated read in that zone leaves it out (see "Rows that need a date" below). `register` adds the SQL function `spent_at_needs_date(spent_at)` bound to the zone (1 also for a value that is not text). `repaired(spent_at)` is the restore repair: a bare date whose year has a `+` sign or extra leading zeros and is 0000–9999 without them becomes `YYYY-MM-DD` (`+02026-07-08`, `+2026/07/08` → `2026-07-08`); anything else is `None`. |
| Store queries | `crates/store/src/read/` (`expenses`, `tags`, `currency`, `app_state`, `backup`, `csv_export`, `recurring`) | Read functions over `&Connection` (list/get, day summaries, stored rates, provisional needs, CSV export). `expenses::list`, `ids` and `day_summaries` take a `&DeviceZone`: `filter_sql` registers the SQL function `device_local_date(spent_at)` bound to that zone on every filtered read, and the range and weekday clauses call it, so counting, sorting and paging stay in SQL. `filter_sql` also registers `spent_at_needs_date` and always adds `NOT spent_at_needs_date(spent_at)`, so these three reads (and the recurring history behind `day_summaries`) skip rows that need a date. `expenses::all` returns every row (CSV export); `expenses::dated` is `all` without the rows that need a date (every report); `expenses::needing_date` lists those rows, oldest id first, with their stored text. The backup module also opens candidate files by path for validation, and `snapshot_to_file` writes a copy of the live database to a file. |
| Store commands | `crates/store/src/write/` (`expenses`, `tags`, `currency`, `app_state`, `backup`, `csv_import`) | Mutations. Multi-statement writes run in one `rusqlite::Transaction` (expense create/update, `set_spent_at` (only `spent_at` and `updated_at`, normalized like a create), `retag_many`, `delete_many`, `restore_many`, tag `update` when it renumbers the tag ID, `rename_category`, `apply_rate`, `rebase_main_currency`, CSV import). Single-statement writes rely on SQLite autocommit (`app_state::put`, tag `create`/`delete`, tag `update` that keeps the ID, expense `delete`, `remember_rate`). Restore uses the SQLite backup API. |
| CSV | `crates/store/src/read/csv_export.rs`, `crates/store/src/write/csv_import.rs` | Configurable-column export with BOM, filtered by dates in the device zone, tags and currency, with a comma, semicolon or tab separator and a preview summary, including each row's exchange rate and main amount; parse + all-or-nothing import that recreates foreign-currency rows from those columns. |
| Backup | `crates/store/src/read/backup.rs`, `crates/store/src/read/backup_values.rs`, `crates/store/src/write/backup.rs` | `stats`, `snapshot_to_file`, `validate_db_file`, `inspect_db_file`, `validate_current_db` (columns, then `backup_values::validate`), `restore_from_file` (returns `RestoreOutcome { repaired_dates }`). |
| Currency + money math | `crates/store/src/currency.rs`, `crates/store/src/expression.rs`, `crates/store/src/money.rs` | Currency table (`CURRENCIES`, `lookup`, `DEFAULT_MAIN_CURRENCY = "PHP"`); exact rational arithmetic (`evaluate_amount`, `convert`, `parse_rate`); decimal rendering (`render_with_symbol`, which takes the stored `i64`: a negative amount reads `−₱0.01` with the U+2212 sign Kotlin `formatMoney` uses, and CSV export writes `-1` / `-0.01`). Restore keeps negative and zero amounts: the Rust display strings and CSV export show them signed, and Home and History format each row's main amount in that row's own main currency; reports count them as 0 minor (`analytics_records` in `crates/ffi/src/store_object.rs`), and `analytics::money::report_exponent` ignores rows that count as 0, so a row left in an older main currency cannot set the report exponent; the History selection total adds only rows whose main currency is the app main currency; `rebase_main_currency` and `apply_rate` skip them and leave them as stored, and `rebase_needs` / `provisional_needs` ask no rate for them. The count those two return covers converted rows only. |
| Analytics | `crates/analytics/src/` (`report`, `overview`, `drill_down`, `drill`, `merge`, `month_curves`, `inflation_steps`, `momentum`, `impulse`, `scenarios`, `tag_defaults`, `extended/`, `normalize`, `money`, `tiers`) | Pure report engines over `analytics::input::Expense`; read `main_amount_minor` (`normalize.rs`). `LocalZone` is `zone::DeviceZone`; the engines take `&LocalZone`. `normalize` gives each row its amount as `i64` minor units at the report's exponent (`report_exponent`: the rows' main-currency exponent); `report`, `overview`, `drill_down`, `drill`, `inflation`, `merge`, `month_curves` and `inflation_steps` add them up exactly and round each derived value (averages, percentiles, baselines, projections, slopes) once with `round_minor`. Growth rows are ordered by the exact fractions of their integer half sums (`growth_pct` is f64 for display only), and rows whose growth is exactly equal keep the order their tag first appears. `extended/` returns its dashboard insights as `InsightText` codes and its scenario presets as `ScenarioPresetKind` codes, each with the values their sentences need (counts, ratios, percents, categories, the 3-month windows, the 50% cut, the 2k floor); `tests/common/render.rs` renders them back to the old English sentences for the golden tests only, so the extended goldens still judge the exact text. `extended/` still computes in f64 major units (`Txn::major`), a port of the old TypeScript engine; it is the one remaining place where money is float before `major_to_minor` (a known gap). `money` holds the one rounding rule (`round_minor`: half away from zero, like the store's `round_to_minor`; `major_to_minor` rounds a major value's shortest decimal form) plus `minor_amount` / `report_exponent`. `merge` combines reports of separate date ranges. |
| FFI facade | `crates/ffi/src/` (`store_object.rs`, `records.rs`, `reports.rs`, `extended.rs`, `momentum.rs`, `impulse.rs`, `scenarios.rs`, `error.rs`) | `#[uniffi::Object] Store` wrapping `Mutex<Connection>`; record conversions; `expenses_needing_date(zone_id)` (`UndatedExpenseOut`: id, amount display, currency, notes, stored `spent_at`, tags), `set_spent_at(id, spent_at, zone_id)`, and `restore_db`, which returns `RestoreOutcomeOut { repaired_dates }`; every report method reads `store::read::expenses::dated`; `momentum(from, to, options, zone_id)` (`MomentumOut`, ADR 0024: only Momentum, with `MomentumOptionsInput { threshold_minor, excluded_tag_ids }`, money in minor units, numeric ratio-bin bounds, and "today" from `Utc::now()` in the zone of the call); `impulse(from, to, options, zone_id)` (`ImpulseOut`, ADR 0025: only Impulse, with `ImpulseOptionsInput { threshold_minor, tag_ids }` where `tag_ids: None` means the default names, Auto and the trend read from the whole history, trend and day-part codes, money in minor units); `what_ifs(zone_id)` (`WhatIfReportOut`, ADR 0026: only Scenarios, the baseline of the last six complete months in minor units, preset and block codes, its rules) with the pure `what_if_apply`, `what_if_solve`, `what_if_goal` and `what_if_rule`, and `saved_what_ifs` / `replace_saved_what_ifs` over `store::scenario_json`; `compare_tags(tag_ids, from, to, zone_id)` (`TagComparisonOut`: months, per-tag `total_minor`, `avg_minor`, `values_minor`, count and share, `grand_total_minor`; like the old app and its `compare-tags-*` goldens, transfer-tagged rows count in `grand_total_minor`, the share denominator); free functions `evaluate_amount`, `convert_amount`, `legacy_major_to_minor` / `minor_to_legacy_major` (the old app's recorded major-unit projections, through `analytics::money`), `currencies`, `inspect_backup`, `validate_backup`, `spending_tiers`, `is_known_zone`, scenario functions (`apply_scenario`, `solve_scenario_savings`, `scenario_goal_timeline`, which take the currency exponent). Every money field of a report record is an `i64` in minor units named `*_minor`: the core reports pass the engine's integers through, and the extended report and scenarios convert once with `major_to_minor`; ratios and percentages stay `f64`; percentiles are `Option` (none for a merged report). Every dated read, and every call that returns expense records (`get_expense`, `create_expense`, `update_expense`, `delete_expenses`, `restore_expenses`, `list_expenses`, `drill_down`, `drill_down_parts`), takes `zone_id: String` (also `overview_ranges` and `analyze_spending_ranges`) and answers an unknown ID with `FfiError::Validation` before it writes anything. The goldens compare money exactly (`tests/fixtures/README.md` lists the 6 values that exact sums changed). |
| Bindgen | `crates/uniffi-bindgen/src/main.rs` | Calls `uniffi::uniffi_bindgen_main()`; kept out of the Android `.so`. |
| Fixtures | `crates/fixtures/src/` (`dataset.rs`, `output.rs`, `main.rs`) | `cargo run -p fixtures` writes `tests/fixtures/synthetic-{v5,v6,v7}.db` + JSON. |
| `:core:ffi` | `apps/android/core/ffi/build.gradle.kts` | `GenerateFfiBindings` (cargo build `--profile bindgen` + `uniffi-bindgen generate --language kotlin`) and `BuildFfiNative` (`cargo ndk ... build -p ffi --release`). |
| `:domain` | `apps/android/domain/src/main/kotlin/.../domain/` | Models (`model/`, `report/`), repository interfaces (`repository/Repositories.kt`, `DebugLogRepository.kt`), `DomainError` with its `ErrorCode` (`error/`; `Network` carries a `transient` flag), `ProvisionalRateRefresher`. |
| `:data` core | `apps/android/data/.../data/core/` (`AkonCore.kt`, `CoreRunner.kt`, `ErrorMapping.kt`, `Mappers.kt`, `RateOriginCodes.kt`, `EventLog.kt`) | `FfiCore` opens `Store`; `CoreRunner` runs calls on the IO dispatcher, maps errors, serializes every write under one `Mutex` (reads are not locked) and emits a change signal after each write. The mappers are strict: a malformed date or month (`storeDate`, `optionalStoreDate`, `storeMonth`; an expense's `spentOn` is `storeDate` of the record's `spent_on`, so a blank one from Rust is an error too) or an unknown rate origin is a `DomainError.Storage`; a blank `rate_date` maps to `null`. |
| `:data` repositories | `apps/android/data/.../data/{expense,tag,report,currency,income,backup,preferences,projection,compare,unusual,momentum,impulse,scenarios,preview}/` | `*RepositoryImpl` classes wired in `DataLayer.kt`, including `DateRepairRepositoryImpl` (`expense/`: `expensesNeedingDate`, `setDate`, which sends the picked day as a bare `YYYY-MM-DD`), `ProjectionRepositoryImpl` (`extended_metrics` with the saved method; recorded projections through `StoredProjectionsCodec` and `AkonCore.legacyMajorToMinor` / `minorToLegacyMajor`), `CompareRepositoryImpl` (`compare_tags`; `CompareTagsCodec`) and `UnusualRepositoryImpl` (`extended_metrics` plus the notes of at most `UnusualSpending.NOTE_LIMIT` flagged rows), and `ReportPreviewRepositoryImpl` (`preview/`: one full-history `extended_metrics` with the saved projection method for both Reports previews, without note lookups). They map months and dates strictly (`storeMonth` / `storeDate`, `StoredDataMalformed`). |
| `:data` rates | `apps/android/data/.../data/rates/` (`RateSource.kt`, `HttpTransport.kt`) | `FrankfurterRateSource` over an injected `HttpTransport` (`UrlConnectionTransport` reads at most the body cap plus one byte), with retry and validation (see Rates refresh); `FrankfurterParser`; `RateRules.originOf`. |
| `:data` SAF files | `apps/android/data/.../data/backup/BackupRepositoryImpl.kt` | `ContentResolverStreams` (`DocumentStreams`) opens `content://` URIs; temp copies in `cacheDir`. |
| `:data` debug log | `apps/android/data/.../data/debuglog/` | `DebugLogFile` (size-capped file in `filesDir`; lines it fails to write are counted and reported once as `debug_log_write_failed dropped=N kind=<class>` with the next line that succeeds), `DebugLogRepositoryImpl` (writes on the application scope; `recordError` logs the kind and the code name). `ProcessExitLog` (when the container is built and logging is on, one `process_exit` event per crash, native crash or ANR that Android 11+ reports since the last check: reason, time, status or signal, and for a Java crash the exception and root-cause class names that `CrashSummaryHandler`, installed in `AkonApplication.onCreate`, left as the process state summary; never a message; the checkpoint is a file in `noBackupFilesDir`, device-only and in no backup). |
| `:data` preferences | `apps/android/data/.../data/preferences/` | `PreferenceKeys`, `PreferenceCodec`, `PreferencesRepositoryImpl` over `app_state`, `StoredValueAudit` (malformed-value log). |
| `:ui:core` | `apps/android/ui/core/src/main/kotlin/.../ui/core/` | Theme presets, components (charts: `SelectableBarChart`, `MonthLineChart` with the History day range (`RangeGestures.kt`), `ForecastChart`, `GroupedBarChart`, `MultiLineChart` (scrubbable, axis in major units through `minorUnit`), `HeatGridChart`, `LaneChart`, label bands that grow with the font; `AdaptiveSheet` and `AkonScaffold(keyboardAware)` pad by the IME; tag picker, rows, `ErrorScreen`, `ResetSettingDialog`), `error/ErrorMessages.kt` (`errorMessage`: `ErrorCode` → catalog string), settings DSL, icons, `format/` (`formatMoney`, `minorToInput`, `minorUnit`, `formatSignedPercent`, `formatUnsignedPercent`, `formatRatio`, `DateFormats`, `formatBytes`), `state/` (`LoadState`, `LoadRetry`, `recoverLoad`), `navigation/Route.kt`, `TestTags`. Test fixtures in `src/testFixtures/.../ui/core/testing/` (`textOverflows`, `afterProcessDeath`) for the feature modules' tests. |
| `:ui:feature:home` | `apps/android/ui/feature/home/` | `HomeScreen`/`HomeViewModel`: pace, breakdown, calendar pages. The Pace page's Where it went card and the Breakdown page share one overview grouped by `Preferences.breakdownGroupBy` (Settings: Group spending by) or the Breakdown toggle; the calendar drags with both neighbor month grids (`CalendarSwipe.kt`, `MonthSwipe`). |
| `:ui:feature:editor` | `apps/android/ui/feature/editor/` | `add/` (keypad sheet, `AddViewModel`), `edit/` (`EditViewModel`), shared `DraftViewModel`. |
| `:ui:feature:history` | `apps/android/ui/feature/history/` | `HistoryViewModel`: timeline and months pages, filter sheet; a month chart's day range is kept in saved state (`DAY_RANGE_STATE_KEY`). Each row shows its main amount in its own main currency (`Expense.toItem`); the selection total counts only rows in the app main currency. |
| `:ui:feature:insights` | `apps/android/ui/feature/insights/` | `InsightsViewModel` (overview and other tabs, Reports summaries: the Projection and Unusual previews share one `ReportPreviewRepository.previews()` load, and each of the Projection, Compare tags and Unusual previews recovers on its own as `*Summary.Failed(code)` with a Retry in its row, so the rest of Insights keeps working), `drill/`, `inflation/`, `projection/` (Projection and year-end), `compare/` (Compare tags), `unusual/` (Unusual spending), `PeriodPicker.kt` (the period chip and range dialog the reports share). Each report screen loads through `LoadState` / `recoverLoad` with `ErrorScreen` and retry, and sends `SaveFailed(code)` events for refused writes. |
| `:ui:feature:tags` | `apps/android/ui/feature/tags/` | `TagsViewModel`, tag/category/icon/color editor sheets. |
| `:ui:feature:settings` | `apps/android/ui/feature/settings/` | `SettingsViewModel`, `currency/CurrencySettingsViewModel`, `advanced/AdvancedViewModel`. |
| `:ui:feature:backup` | `apps/android/ui/feature/backup/` | `BackupScreen` (SAF launchers), `BackupViewModel`; `csv/`: the CSV export screen (`CsvExportScreen`, `CsvExportContent`, its sheets, `CsvExportViewModel`, ADR 0036). |
| `:ui:feature:more` | `apps/android/ui/feature/more/` | `MoreScreen` (a **Sync and account** row with the sync status when the app has a sync repository, a **Needs a date** row with the count while any expense needs a date), `about/AboutContent`, `needsdate/` (`NeedsDateScreen`, `NeedsDateContent`, `NeedsDateViewModel`, `Route.NeedsDate`). |
| `:ui:feature:sync` | `apps/android/ui/feature/sync/` | `hub/` (`SyncScreen`/`SyncViewModel`: the status page by `SyncState` and stop code, devices, the remove, new-key, rotate, sign-out and delete dialogs), `create/`, `signin/`, `recover/`, `passphrase/`, `reset/` (one screen and view model each), `common/` (`PassphraseMeter` assessed off the main thread, `RecoveryKeyFlow` and `KeyPage` with last-group confirmation, `FirstSyncPage`, `SecureWindow`, printing). Routes `Route.Sync*`. |
| `:konsist` | `apps/android/konsist/src/test/kotlin/.../konsist/CodeRulesTest.kt` | Architecture and code-rule tests. |
| `:app` | `apps/android/app/src/main/kotlin/com/wineff/akonmoney/` | `MainActivity`, `AppContainer`/`DataAppContainer` (builds the one `SystemZoneClock` and the one application scope from `ApplicationScope.kt`), `shell/AkonApp.kt`, `shell/AppViewModelFactory.kt`, `shell/Screens.kt`, `shell/ScreenLog.kt`. |

## Data flows

### Add expense

1. `Route.AddExpense` opens `AddExpenseSheet` (`ui/feature/editor/.../add/AddSheet.kt`); `AppViewModelFactory.add`
   builds `AddViewModel` with `container.expenses`, `container.currency`, a `SavedStateHandle` and the route seed.
2. `Keypad` keys call `AddViewModel.onKey`, which edits the draft text via `ExpressionInput.apply`
   (`ExpressionInput.kt`); the draft is saved to `SavedStateHandle` (`DraftViewModel` init).
3. Live preview: `DraftViewModel.amount` calls `CurrencyRepository.evaluateAmount` →
   `CurrencyRepositoryImpl.evaluateAmount` → `AkonCore.evaluateAmount` → FFI `evaluate_amount`
   (`store_object.rs`) → `store::expression::evaluate_amount` (exact ratio, rounded to the currency exponent).
4. Rate preview: `DraftViewModel.rate` → `CurrencyRepository.rateFor` (see Rates refresh). The main-amount
   preview (`DraftViewModel.conversion`) and the manual-rate footnote (`DraftViewModel.ratePreview`) call
   `CurrencyRepository.convertAmount` → FFI `convert_amount` → `store::expression::convert`, the function a
   save uses, so the preview equals the stored `main_amount_minor`. A conversion the core refuses (rounds to
   zero, overflows) shows as `Conversion.invalid` ("Can’t convert this amount at …").
5. `AddViewModel.save` → `rateForSave`: same currency → no rate; a manual rate (`setManualRate` →
   `store.rememberRate`, source `manual`) → use it; otherwise `rateFor`, and `NeedsManualRate` opens
   `EditorDialog.ManualRate` and saves after confirmation.
6. `expenseDraftOf` builds `ExpenseDraft(amount = DraftAmount.Expression(...), currencyCode, rate, spentAt)` →
   `ExpenseRepository.create` → `ExpenseRepositoryImpl.create` → `runner.write { store.createExpense(inputOf(draft)) }`;
   `inputOf` re-evaluates the expression with `core.evaluateAmount` into `NewExpenseInput.amountMinor`.
7. FFI `Store::create_expense` → `store::write::expenses::create` opens a transaction → `create_in`:
   `validate`, then `write::currency::convert_for` (main currency from `app_state` key
   `akon-money:main-currency:v1`, default PHP; foreign currency without a rate is a validation error;
   `expression::convert` gives the exact `main_amount_minor`).
8. `INSERT INTO expenses` stores `amount_minor`, `currency_code`, `currency_exponent`, `main_amount_minor`,
   `main_currency_code`, `exchange_rate`, `rate_source`, `rate_date`; `set_tags` writes `expense_tags`; commit.
9. `CoreRunner.write` emits on `changes`, so every `runner.observe` flow (lists, reports) re-queries.

### Report rendering

1. Home: `HomeViewModel` combines `reports.monthPace(today)` and `reports.overview(monthStart, today, today, groupBy)`, where
   `groupBy` is the Group spending by setting or the Breakdown toggle (D-95).
   Insights: `InsightsViewModel` uses `reports.analyzeSpending(ranges)` and `reports.overview(ranges, today, groupBy)`
   with one range per run of picked months (`monthRuns`, `MonthRuns.kt`); `DrillViewModel` uses
   `reports.drillDown(filter, from, to, today)` and, for picked months, `reports.drillDown(parts, today)`.
   The FFI (`overview_ranges`, `analyze_spending_ranges`, `drill_down_parts`) computes each range and
   combines them with `analytics::merge`: a lone range comes back unchanged; otherwise sums, shares
   and averages over the combined parts, no baseline, change or highlights, an unknown median, and
   a drill-down share of the combined window spending (`DrillDown.window_total`). On screen this
   changes one case from the old Kotlin merge (accepted by the owner): when the drilled group spent
   nothing in one of the picked months, that month's spending now counts toward the denominator,
   so the share is lower (for example 17% where the old screen showed 23%).
2. `ReportRepositoryImpl` (`data/report/`) wraps each in `runner.observe`, passing ISO date strings and
   `zoneId()` (`CoreRunner.kt`): the `Clock` zone's `normalized().id`, so a region zone goes as its
   IANA name (`Asia/Manila`) and a fixed-rule zone as its offset (`+08:00`, `Z`). If
   `core.isKnownZone` says the bundled tz database lacks the name, it sends the zone's current
   offset instead. The clock is the app's one `SystemZoneClock`, which re-reads the device zone on
   every call, so a zone change takes effect on the next query.
3. FFI `Store::month_pace` / `overview` / `analyze_spending` (`store_object.rs`) load every row with
   `store::read::expenses::all`, convert via `analytics_records` (carrying `main_amount_minor`), then call
   `analytics::overview::month_pace`, `analytics::overview::overview_grouped`, or
   `analytics::normalize::spending_only` + `filter_by_date_range` + `analytics::report::analyze`.
4. `spending_only` drops expenses with any transfer tag (`is_spending_expense`); amounts use
   `main_amount_minor`, falling back to `amount_minor` (`normalize.rs`).
5. Results map to `*Out` records (`crates/ffi/src/reports.rs`) with money as `i64` minor units →
   domain models (`ReportMappers.kt`, e.g. `MonthPace.spentMinor: Long`). Derived money the screens
   show (overview `per_day`, month pace `change_vs_previous`) is computed in Rust.
6. Kotlin only formats: `paceSummary` (`HomeMappers.kt`) and `InsightsMappers.kt` use
   `formatMoney(minor, currency, FractionMode.Never)` (`ui/core/format/MoneyFormat.kt`) and
   `formatSignedPercent`; chart bars take the minor values as `Double` heights.

### Rates refresh

1. Trigger: `MainActivity.onStart` → `container.rateRefresher.onForeground()`. `ProvisionalRateRefresher`
   (`:domain`) skips if a run is active or the last start in this process was under
   `MIN_INTERVAL = 1 day` (the time is kept in memory only, read from the app clock). The run is
   launched on the one application scope; a `DomainError` from the run is logged as
   `provisional_refresh_failed`, and any other failure reaches the scope's handler, which logs
   `background_failure`.
2. `refresh` is `CurrencyRepositoryImpl.refreshProvisional`: returns 0 unless the `akon-money:online-rates:v1`
   preference allows online rates.
3. `store.provisionalRateNeeds()` → `store::read::currency::provisional_needs`: distinct
   `(currency_code, rate_date)` of expenses with `rate_source = 'ecb_provisional'`.
4. For each need, `fetchOrNull` → `FrankfurterRateSource.fetch(base, symbol, date)`:
   `GET https://api.frankfurter.dev/v2/providers/ecb/rate/{base}/{symbol}?date={date}` (the ECB
   provider route; the unscoped `/v2` routes blend other providers, `docs/facts.md` F-43) through the
   `HttpTransport`. An `IOException`, HTTP 429 or 5xx is retried once after 500 ms; other statuses
   (such as `/v2`'s 404 and 422), answers over 8 KiB and invalid answers fail at once. `FrankfurterParser` reads the one
   `{date, base, quote, rate}` object, checks that `base` and `quote` match the request, that `date` is
   an ISO date and that `rate` is a number above 0, and keeps it as `BigDecimal.toPlainString()` text so Rust
   `parse_rate` accepts it. Only currencies with `onlineRates` on both sides are fetched. A failure
   is logged as `rate_fetch_failed`; a transient one (`DomainError.Network.transient`) stops the rest
   of the batch from asking the network, while a 404 or a bad answer for one pair does not.
5. `RateRules.originOf`: published date ≥ requested date, or requested date before today → `Ecb`;
   otherwise `EcbProvisional`. Only `Ecb` results are applied.
6. `runner.write { store.applyRate(code, rate) }` → `store::write::currency::apply_rate` in one transaction:
   `remember_rate` upserts `exchange_rates (from_code, to_code, rate_date, rate, source, fetched_at)`
   keyed by `(from_code, to_code, rate_date)`, then recomputes `main_amount_minor`, `exchange_rate`,
   `rate_source`, `rate_date` for matching provisional rows.
7. Editor lookups (`CurrencyRepositoryImpl.resolve`): a cached `stored_rate` is used unless it is missing
   or provisional; then it fetches and `rememberRate`s through `runner.write`. If the fetch fails, a
   cached provisional rate is still used (`known = fetched ?: cached`); with no rate at all it returns
   `NeedsManualRate(latestRate)`.
8. Main-currency change: `changeMainCurrency` → `store.rebaseRateNeeds` → resolve each → 
   `store.rebaseMainCurrency` → `write::currency::rebase_main_currency` (rewrites every row and the
   `akon-money:main-currency:v1` key in one transaction).

### Backup and restore

1. `BackupScreen` registers SAF launchers: `CreateDocument(BACKUP_MIME_TYPE)` for create,
   `OpenDocument()` for restore (`BackupScreen.kt`).
2. Create: `BackupViewModel.createBackup(uri)` → `BackupRepository.snapshot(FileLocation.Document(uri))` →
   `store.snapshotDb(temp)` → `store::read::backup::snapshot_to_file` (SQLite online backup of the live
   connection, includes `app_state`) → temp file copied to the document via `ContentResolverStreams.openOutput`;
   temp and `-wal`/`-shm` side files deleted.
3. Restore pick: `onRestorePicked(uri)` → `BackupRepositoryImpl.validate` copies the document to `cacheDir`
   (`withLocalCopy`) → `core.validateBackup` → FFI `inspect_backup` → `inspect_db_file`: read-only open,
   `PRAGMA quick_check`, `foreign_key_check`, `user_version` must be in `1..=SCHEMA_VERSION` (newer is
   refused), and `expenses`/`tags`/`expense_tags` must exist; returns counts for the confirm dialog.
4. Confirm: `confirmRestore` → `BackupRepositoryImpl.restore` → `store.restoreDb(path)` →
   `store::write::backup::restore_from_file`: validates again, opens the temp copy with
   `db::open_without_backup` (which migrates a v5/v6 file to v7 and writes no pre-migration copy
   next to it), `validate_current_db` checks every column the app reads and then its values
   (`read/backup_values.rs`), then `rusqlite::backup::Backup` copies it over the live connection.
   The value check reads `expenses` and `exchange_rates` once each, row by row, and refuses the
   candidate with `invalid backup: expense <id> has …` (or `saved exchange rate <rowid> has …`)
   for: a `spent_at` that is not text; a non-integer `amount_minor` / `main_amount_minor`;
   a currency code `currency::lookup` does not know (`currency_code`, `main_currency_code`,
   `from_code`, `to_code`, and the `akon-money:main-currency:v1` setting); a `currency_exponent`
   that is not an integer in 0–18 (the CSV import range); a rate source
   `RateOriginCodes` cannot parse (trimmed, any case); a `rate_date` that is not strict
   `YYYY-MM-DD` (blank is allowed on expenses only, as `optionalStoreDate` reads it). The
   pick-time `inspect_backup` does not run it, so such a file is refused when the restore is
   confirmed, still before anything is replaced. A `spent_at` text that has no readable date or
   a year outside 0000–9999 is **not** refused (the owner's choice: older versions could store
   `+12026-07-08` or `-0001-01-01` from a hand-edited CSV); its text is kept and the row needs a
   date. Then `restore_from_file` repairs, in one transaction on the candidate copy, every
   `spent_at` that `spent_at::repaired` can rewrite unambiguously, and the backup API copies the
   candidate (with the repairs) over the live connection in the same step. `BackupRepositoryImpl.restore`
   logs `restore_dates_repaired count=<n>` (store service, never the values) when it repaired any.
5. Coverage: `inspect_counts_the_rows_of_older_backups_without_changing_them` (v5/v6/v7 fixtures),
   `every_committed_fixture_restores`, `restores_a_v4_backup_after_migrating_it`,
   `restore_repairs_only_unambiguous_bare_date_years_and_counts_them`,
   `a_candidate_whose_only_problem_is_an_unreadable_spent_at_restores_with_the_text_kept`,
   `validation_rejects_a_future_schema_version`, the `read::backup_values` tests (one per stored
   `spent_at` shape and one per refused value), and
   `snapshots_and_pre_migration_copies_keep_the_format_older_sqlite_reads`.

### Rows that need a date

1. A row needs a date when `store::spent_at::needs_date` says so for the zone of the call; every
   read below, rebase needs and the Needs a date list pass the same zone, so they agree. Such rows reach the live
   database only through a restore of an old backup (above) or a live database from v0.4.x that
   already held one; nothing migrates or rewrites them on open.
2. Reads that leave them out: `list_expenses`, `day_summaries` and `ids` (so History, Home's
   calendar, `firstSpentOn` and the More header count), every report (`analyze*`, `overview*`,
   `month_pace`, `drill_down*`, `category_series`, `compare_tags`, `extended_metrics`, `momentum`, `impulse`, `what_ifs`,
   `lifestyle_inflation_steps`, `month_curves`, which read `expenses::dated`), and
   `rebase_rate_needs`. `rebase_main_currency` still refuses while a foreign-currency row needs a
   date (`missing rate …` or `… has an unreadable date`), so no row is left in the old main
   currency. CSV export keeps them, with `spent_at` as stored (the date-only column falls back to
   that text). `db_stats` and tag usage (the Tags screen counts) count every stored row, these included, on purpose.
3. `MoreViewModel` observes `DateRepairRepository.expensesNeedingDate()`; while the list is not
   empty, More shows **Needs a date** with the count (a row in More, like Mihon's queue entries,
   rather than a banner on History, which stays the daily view). It opens `Route.NeedsDate`.
4. `NeedsDateViewModel` lists each row (amount display, tag names, note, "Saved as: <stored
   text>"); the row being dated is the `needs_date_picked` key in `SavedStateHandle`, shown as
   `NeedsDateDialog.PickDate`. Saving calls `setDate` → FFI `set_spent_at` with the picked day as
   a bare `YYYY-MM-DD` (read as its own date in every zone) → `write::expenses::set_spent_at`.
   Amount, currency, conversion, rate and tags are kept: a foreign-currency row is not re-rated,
   so it keeps the main amount and exchange rate it was saved with (in the backup), and its
   `rate_date` can differ from the new day. The write emits a change signal, so the row leaves
   the list and appears in History.

### CSV export and import

1. Export: the Backup screen's **Export CSV…** opens `Route.CsvExport` (ADR 0036). `CsvExportViewModel`
   keeps a `CsvDraft` in its `SavedStateHandle` (preset, columns, format, date range, tags, currency) and
   builds a `CsvExportRequest`: `CsvLayout.exportColumns()` (the ticked columns in order, with
   `tags_as_ids`, `amount_minor_divided` and `spent_at_date_only` set from the format on their own
   columns), a `CsvExportFilter` (inclusive dates from the range, included and excluded tag ids, a
   currency) and a `CsvSeparator`. The built-in presets are `domain.model.CsvPresets`; saved presets are
   `akon-money:csv-presets:v1` (`CsvPresetCodec`). The core's default columns are
   `id, amount_display, amount_minor, currency_code, currency_exponent, notes, spent_at, tags`, then the
   rate columns `exchange_rate, rate_source, rate_date, main_amount_minor, main_currency_code` (new
   columns only ever go at the end); the screen reads their headers from `default_csv_columns`.
2. Every change asks `CsvExportRepository.summary` → `store.csvExportSummary(columns, filter, separator,
   zoneId())` → `csv_export::summary`: every expense is read, `keeps` applies the filter (a row that needs
   a date is left out once any date bound is set), and the result is the preview (header and three rows,
   `\n`-joined), the row count, the exact file size and the currencies in use. **Save** →
   `export(request, target)` → `export_csv_filtered` → `filtered_csv_bytes`: UTF-8 BOM + RFC 4180 rows
   (a field holding `"`, the separator, CR or LF is quoted), `\r\n` line ends; written via `openOutput`.
   **Share** writes the same bytes to `cacheDir/csv-share/` (emptied first, and when `DataLayer` starts) and returns a `FileProvider`
   URI for `ACTION_SEND`. `csv_bytes` (the Backup row's size and the old FFI `export_csv`) is the same
   export with no filter and commas, pinned by goldens.
   `spent_at` is written as stored (also for a row that needs a date); with `spent_at_date_only` it is the device-zone local date
   (`DeviceZone::local_date`, the same date History and `spent_on` show) as `YYYY/MM/DD`, and text
   with no readable date is written as it is. The rate columns are the stored `exchange_rate` text,
   `rate_source` code (`same`, `ecb`, `ecb_provisional`, `manual`), `rate_date`, and
   `main_amount_minor` (integer minor units, or with `main_amount_divided` the main amount divided by the main currency's exponent under the default header `main_amount`, which import reads as a decimal) with `main_currency_code`; a main-currency row
   writes `1,same,,<amount>,<main>`.
3. Import: `importCsv(uri)` reads the document bytes → `store.importCsvSummary(bytes)` → FFI requires UTF-8 →
   `write::csv_import::expenses_from_csv` (all parsing in Rust; the separator is one whose split of the header line finds `amount_minor`, then the one seen most often outside quotes, comma then semicolon then tab on a tie; a minus sign on a main-currency row's amount imports it negative, as a restore keeps it): required `amount_minor`, `spent_at`, `tags`
   (any order); optional `notes`, `currency_code`, `currency_exponent` and the five rate columns; other
   columns are ignored. Each refusal below is a `Csv*` `ErrorCode` carrying its line and values; the
   quoted texts are its debug detail. A `currency_code` must be a known code (else `line N: unknown currency`), and a
   `currency_exponent` that disagrees with it is a `line N:` error; `spent_at` years must be 0000–9999.
   A non-blank `rate_source` must be a known code (case-insensitive), an `exchange_rate` needs a
   `rate_source`, `main_currency_code` must be a known code and `main_amount_minor` an integer, each
   else a `line N:` error.
4. `import_rows_summary` runs one transaction: tag values resolve as numeric ids (unknown id → error) or
   case-insensitive names; missing names are created with category `Custom` and the default color.
   A row whose `main_currency_code` is not the current main currency is refused (rebasing is its own
   flow). A row in another currency than the main one needs `exchange_rate` (else `line N: <code> rows
   need an exchange rate; only <main> rows can be imported`), a `rate_source` other than `same`, a
   `YYYY-MM-DD` or `YYYY/MM/DD` `rate_date` (the data layer parses it back with `LocalDate.parse`),
   `main_amount_minor` and `main_currency_code`; it is created with that `RateInput`, and the main
   amount the rate gives must equal the exported `main_amount_minor`. A row that resolves to the main
   currency (its `currency_code`, or none) is refused when it carries a `rate_source` other than
   `same` or a `main_amount_minor` other than its `amount_minor`, so a foreign row exported without
   `currency_code` is not relabeled; otherwise it ignores the rate columns, and a row without a
   currency code is stored in the main currency. Any refusal
   imports nothing. Each row goes through `write::expenses::create_in`; imported rates are not
   written to `exchange_rates`. Returns `imported` and `created_tags`.

## Cross-cutting

- **Errors**: every failure the user can see is one variant of the closed `store::error::ErrorCode`
  (`crates/store/src/error.rs`), carrying the values its message needs (CSV line, currency codes,
  expense or saved-rate id, column, limits, schema versions); there is no free-text validation.
  `StoreError::Validation(ErrorCode)` and `StoreError::code()` (`NotFound`, `StorageFailed` for SQLite,
  `FileFailed` for I/O, `ExpenseDateUnreadable` for `UnreadableDate`) →
  `FfiError { Validation | NotFound | Storage { code, detail } }` (`crates/ffi/src/error.rs`; the enum
  crosses UniFFI through `uniffi::remote`, so Kotlin gets one sealed class per code). `detail` is the
  code's English `Display`: it leaves out amounts but may echo a CSV cell value (an unknown currency
  or rate source), so neither it nor the generated `FfiException.message` (which prints the code's
  values) is ever logged or shown (`crates/store/tests/error_codes.rs` asserts the code of every path). → Kotlin `FfiException` →
  `DomainError(code)` in `mappingErrors` (`data/core/ErrorMapping.kt`, `ErrorCodes.kt` maps each FFI
  code to the domain `ErrorCode` in `domain/error/`, dropping debug-only values such as SQLite causes).
  Kotlin-side failures have codes too: `FileFailed` (an `IOException`; its detail is the class name,
  never a URI), `StoredDataMalformed` (the strict mappers), `StoredValueMalformed`, and the rate service
  (`RateServiceUnreachable`, `RateServiceRefused(status)`, `RateAnswerInvalid`). Screens show an error
  only through `errorMessage(code)` (`ui/core/error/ErrorMessages.kt`, strings and plurals in
  `ui/core` `strings.xml`); internal codes read as the generic "Something went wrong". A main-currency
  change refused because a foreign-currency row needs a date (`spent_at::needs_date`: no readable
  date, or a year outside 0000–9999 in UTC or in the device zone; checked before any rate date) is `MainCurrencyNeedsDates` and points to More › Needs a date;
  `set_spent_at` refuses an unreadable new date with `DateInvalid`, and the Needs a date screen's
  `SaveFailed` carries only the code. The debug log records `error kind=<kind> code=<snake_case code>` and
  no detail text (`logName` in `domain/error/ErrorCodeNames.kt`); `rate_fetch_failed`,
  `provisional_refresh_failed` and `background_failure` add the same `code` for a `DomainError`. A
  refused expense value names its `BackupValueProblem` (non-integer, unknown, out of range, malformed,
  or a `spent_at` that is not text) and a refused saved rate its `SavedRateProblem` (unknown,
  malformed), each with its own string. `mappingErrors` also maps
  `IOException`, and a UniFFI `InternalException` (an unexpected call status or handle error), to
  `DomainError.Storage`; the debug-log readers (`lines`, `info`) use it too. A Rust panic is not
  survivable: the `.so` is always built with the release profile, which sets `panic = "abort"`, so a
  panic ends the process. Non-test code in `store`, `zone`, `analytics` and `ffi` is therefore
  linted (a `cfg_attr(not(test), warn(...))` block in each `lib.rs`, an error under
  `scripts/check.sh`) against `indexing_slicing`, `string_slice`, `panic`, `unreachable`, `todo`
  and `unimplemented`, on top of the workspace's `unwrap_used` / `expect_used`; `store`, `zone`
  and `ffi` also deny `arithmetic_side_effects` (checked or saturating operations instead).
  `analytics` does not yet: it has 98 such sites, mostly counters, month indexes and money sums
  that wrap instead of panicking in release, and its integer divisions are all by non-zero
  constants or checked powers of ten.
  `CoreRunner.reporting` forwards each `DomainError` to `DebugLogRepositoryImpl.recordError`. Network
  failures are `DomainError.Network` (`RateSource.kt`). Data the store returns in an unexpected shape
  (a malformed date or month, an unknown rate origin) is a `DomainError.Storage`, never a default.
- **Background work**: `DataAppContainer` builds one `SupervisorJob` scope (`applicationScope` in
  `ApplicationScope.kt`) with a `CoroutineExceptionHandler` that logs `background_failure kind=<class>`.
  The debug-log writer and `ProvisionalRateRefresher` run on it. The Konsist rule
  `only ApplicationScope builds a coroutine scope` keeps other `CoroutineScope(`, `SupervisorJob(` and
  `GlobalScope` out of `src/main`.
- **Time**: `DataAppContainer` builds one `SystemZoneClock` (re-reads `ZoneId.systemDefault()` on each
  call) and passes it to `DataLayer` and `AppViewModelFactory`. Every Rust read that needs a local
  date gets the zone ID from `CoreSession.zoneId()` and reads each instant with the offset the zone
  had at that instant (`crates/zone`), so days and months stay right across daylight saving time.
  Stored `spent_at` values are never rewritten: the old app's UTC (`…Z`) rows, newer `+08:00` rows
  and bare dates are all read as they are. The Konsist rule
  `only AppContainer reads the system clock` bans `Clock.system*`, `System.currentTimeMillis`,
  `ZoneId.systemDefault` and argument-less `now()` elsewhere in `src/main`.
- **UI error and load states**: every screen state carries `load: LoadState` (`Loading`,
  `Content`, `Empty`, `Error`; `ui/core/state/LoadState.kt`). Each view model ends its repository
  flows with `recoverLoad(loadRetry) { … LoadState.Error … }` before `stateIn`/`shareIn`
  (`ui/core/state/LoadRetry.kt`), so a `DomainError` (including the `Storage` errors of the strict
  mappers) becomes the error state instead of a crash; `retry()` collects the flows again. Content shows `ErrorScreen`
  (`ui/core/components/ErrorScreen.kt`, generic text, **Try again**). Backup, More and
  Settings › Advanced keep their actions and show an inline retry row instead. Failed preference
  writes send a `SaveFailed(cause)` event and a generic "Couldn’t save that change" snackbar. Other
  failures (Backup, editor, History, Home, Tags, Settings › Currency, the shell's undo) carry the
  `ErrorCode` in their event or dialog state and show `errorMessage(code)`.
- **Dates and times**: `ui/core/format/DateFormats.kt` is the only place that builds date
  patterns (`DateSkeleton` → `DateFormat.getBestDateTimePattern`, so day/month order follows the
  locale); times follow the phone's 12/24-hour setting through `is24HourClock()`. Plain-JVM unit
  tests (no Android runtime, `Build.VERSION.SDK_INT == 0`) fall back to fixed English patterns;
  Robolectric and Roborazzi tests use `getBestDateTimePattern` like a device. Konsist bans
  `ofPattern(` in `ui/` outside `ui/core/format/`.
- **Settings**: stored as strings in the `app_state` table (v6) through `store.putAppState` / `listAppState`;
  keys in `PreferenceKeys` (`data/preferences/PreferenceCodec.kt`), decoded by `PreferenceCodec.decode`.
  The reports keep the old app's `akon-money:metrics:projection-method:v1` (raw string),
  `akon-money:metrics:projection-store:v1` (JSON, major-unit numbers in `JSON.stringify` form) and
  `akon-money:metrics:compare-tags:v1` (JSON id array), plus `akon-money:compare-period:v1`.
  Momentum saves `akon-money:momentum:settings:v1`
  (`{"threshold_minor":…,"currency":…,"excluded_tag_ids":[…]}`, tag ids sorted, ADR 0024), and
  Impulse saves `akon-money:impulse:settings:v1`
  (`{"threshold_minor":…,"currency":…,"tag_ids":[…] or null}`, `null` for the default names, ADR 0025).
  Scenarios saves `akon-money:scenarios:settings:v1`
  (`{"growth_basis_points":…,"chart_years":…,"goal_minor":…,"set_aside_minor":…,"currency":…}`, ADR 0026)
  and reads and writes the old app's `akon-money:metrics:saved-scenarios:v1` only through the Rust
  codec `store::scenario_json`, which refuses any value it cannot write back byte for byte.
  Recording a projection refuses a malformed saved value (`StoredValueMalformed`) and keeps the
  bytes of the entries already saved.
  A stored value that does not parse still reads as before (usually the default), and
  `PreferenceCodec.malformedKeys` makes `StoredValueAudit` log `stored_value_malformed key=<key>` once
  per key while it stays malformed (never the value). The merge-writes `setTagIcon` and
  `setInsightsGroupBy` refuse to overwrite a value that is not a JSON object
  (`DomainError.StoredValueMalformed`, a `DomainError.Storage`) and keep entries they do not
  understand. The way out is an explicit reset, `resetTagIcons()` / `resetInsightsFilter()`, which
  writes the codec default (`{}`, `{"preset":"all","from":"","to":""}`) and logs
  `stored_value_reset key=<key>`. A refused merge reaches Insights as
  `InsightsEvent.FiltersUnreadable` (group-by) and Tags as `TagsEvent.IconsUnreadable` (tag icon,
  after the tag itself is saved or deleted). Their snackbar offers **Reset**, which opens
  `ResetSettingDialog` (`ui/core/components/`; the dialog state is kept in `SavedStateHandle`).
  Confirming first writes the original change again (the group-by, or the tag's icon); only if
  that is refused again (`StoredValueMalformed`) does it call the reset, write the change and show
  `FiltersReset` / `IconsReset`, so a value that became readable meanwhile (for example after a
  restore) is left alone. Cancelling writes nothing. Any other write failure keeps the generic
  `SaveFailed` / `SavedWithoutSettings` message and never offers a reset.
  Backups carry them because snapshots copy the whole database.
- **Root preferences**: `AkonApp` reads `preferences()` through `rootPreferences`
  (`app/.../shell/RootPreferences.kt`). On a `DomainError` it shows `Preferences()` (display only,
  never written) if nothing was shown yet, keeps the last stored preferences otherwise (also after a
  background/foreground re-collection: the shown state belongs to the remembered flow), and
  resubscribes after 1 s, doubling up to 30 s (`RootPreferencesConstants`) while the app is visible.
- **Dependency rules** (`apps/android/konsist/src/test/kotlin/com/wineff/akonmoney/konsist/CodeRulesTest.kt`):
  `domain stays free of Android and generated bindings`, `only the data layer touches the generated bindings`,
  `feature modules do not depend on each other`,
  `feature modules never import the data layer or the generated bindings`, plus no-comments,
  string-resource, `TestTags`-only test tags, `screens show errors through their code, never the error text` (no `.message`, `.localizedMessage` or error `.detail` in `ui/*` and `app` main sources), no literal content descriptions or labels, no
  one-letter names (except drawing `x`/`y`), date-pattern, catch-name (no `catch (ignored…)` in
  `data`, `domain`, `app`, `core/ffi`), clock and scope rules, and three money rules for
  `ui/feature/*/src/main`: rounding and arithmetic calls (`RoundingMode`, `MathContext`,
  `roundToLong`/`roundToInt`, BigDecimal and operator methods), any `BigDecimal` or `java.math` use,
  and money sums (`sumOf`, `.sum()`, `fold(`). Each rule holds an exact allowed count per file; any
  other file must have none. Each `ui/feature/*/build.gradle.kts`
  depends only on `:domain` and `:ui:core`.
