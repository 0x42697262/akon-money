# Architecture decision records

Each file is `NNNN-title.md` with Context, Decision and Consequences. The original decisions were
made in local planning notes (`docs/planning/`, gitignored) that are not in the repo. These ADRs
were reconstructed afterwards from `git log`, the code and the tracked docs. Where the reason is
not recoverable, the ADR says "Reason not recorded" and states only what was decided.

New decisions get the next number here instead of a planning-note ID.

## Records

| ADR | Decision |
|---|---|
| [0001](0001-rust-core-with-uniffi.md) | Rust core exposed to Kotlin through UniFFI |
| [0002](0002-schema-v7-multi-currency.md) | Schema v7: multi-currency with an exact main-currency amount |
| [0003](0003-app-state-byte-compatible-keys.md) | Settings live in `app_state` with byte-compatible keys |
| [0004](0004-mihon-screen-pattern-and-voyager.md) | Mihon screen pattern and Voyager navigation |
| [0005](0005-frankfurter-rate-source.md) | Frankfurter (ECB) as the exchange-rate source |
| [0006](0006-local-only-releases.md) | Local-only signed releases |
| [0007](0007-synthetic-fixtures-only.md) | Synthetic, byte-reproducible fixtures only |
| [0008](0008-bundled-material-symbols-font.md) | Bundled Material Symbols icon font for tag icons |
| [0009](0009-history-grouping-summary-rows.md) | History groups by month, week or day as summary rows |
| [0010](0010-deliberate-swipe-delete-history-only.md) | Delete only on a long deliberate swipe, and only in History |
| [0011](0011-scrollable-tag-pill-strip.md) | Overflowing tag pills scroll sideways without starting a row swipe |
| [0012](0012-tag-sheet-chip-icons-repeat-label.md) | Searchable tag sheet, tag icons on chips and the repeat label |
| [0013](0013-remove-more-income.md) | Remove More → Income |
| [0014](0014-shared-tag-picker-for-history.md) | History bulk Add tags / Remove tags use the shared tag picker |
| [0015](0015-where-it-went-grouping-setting.md) | Group spending by tags by default, chosen in Settings |
| [0016](0016-home-calendar-swipe-month.md) | Swipe the Home calendar grid to change month |
| [0017](0017-history-month-running-total.md) | History months show the running total against the normal month |
| [0018](0018-amounts-never-cut.md) | Keep every digit of breakdown and tier amounts |
| [0019](0019-insights-reports-projection-compare-unusual.md) | Insights → Reports: Projection and year-end, Compare tags, Unusual spending |
| [0020](0020-history-month-day-range.md) | Select a day range on the History month chart |
| [0021](0021-keyboard-safe-sheets-and-forms.md) | Keep sheets, search lists and forms above the keyboard |
| [0022](0022-release-apk-from-github-actions.md) | Build the signed release APK in GitHub Actions on a version tag |
| [0023](0023-ci-and-caches.md) | Check every push to main and every pull request, and warm the release caches from main |
| [0024](0024-momentum-report.md) | Insights → Reports: Momentum, on its own Rust path with saved settings |
| [0025](0025-impulse-report.md) | Insights → Reports: Impulse, on its own Rust path with saved settings |
| [0026](0026-scenarios-report.md) | Insights → Reports: Scenarios (what-ifs), on its own Rust path, with the old saved what-ifs kept byte for byte |
| [0027](0027-robolectric-offline-android-all.md) | Robolectric reads the android-all jar that Gradle resolved and verified, never the network |
| [0028](0028-release-reuses-ci.md) | The release build skips `scripts/check.sh` when CI on main already passed on the same commit |
| [0029](0029-server-model-e2ee-op-log-sync.md) | Server model with end-to-end encrypted op-log sync (planned; the app stays local-only until sync ships) |
| [0030](0030-sync-server-on-cloudflare.md) | The sync server: host-neutral rules in `crates/sync-server`, a thin Cloudflare adapter (built, not deployed) |
| [0031](0031-self-host-first.md) | Self-host first: `akon-sync` on a home server behind Cloudflare Tunnel, registration modes and one-time invites (built, not deployed) |
| [0032](0032-receipt-import-parser-first.md) | Receipt import: one expense per printed row, read by on-device OCR and a Rust parser, no schema change, tags from history (M1a built) |
| [0033](0033-generic-default-tags-for-new-installs.md) | Generic default tags and categories for new installs, written when the database is created; existing databases keep their tags, no migration |
| [0034](0034-one-tag-suggestion-core.md) | One tag-suggestion core for Scan and the editor: payees in confirmation notes, generic words never matched, fee rows learn per payee, the memory derived from tagged expenses, no model |
| [0035](0035-usually-next.md) | "Usually next": History ghost rows for the expenses usually saved within 30 minutes of one saved today, with their usual amount and tag set; dismissals in one synced setting |
| [0036](0036-csv-export-screen-and-tag-filter-mode.md) | A CSV export screen (presets, date, tag and currency filters, a core preview, saved presets that sync, Share) and one tag picker with a filter mode for the History filter and the export |
| [0037](0037-scan-several-photos.md) | Scan up to 10 photos in one batch (read one after another, each its own section or tab with its own date and note, Retry / Retake / Skip, remove with Undo, one atomic save), a device-only progress detail setting (Minimal to Technical) and the CSV Share icon |

## Planning IDs cited in commits and tracked files

Found with `git log --format='%h %s%n%b' | rg -o '[DA]-[0-9]{2,}'` and
`git grep -nE '[DA]-[0-9]{2,}'`.

| ID | Cited in | ADR |
|---|---|---|
| A-11 | `IncomeRepositoryTest.kt` (`akon-money:<name>:v1` key naming) | [0003](0003-app-state-byte-compatible-keys.md) |
| D-24 | `tests/fixtures/README.md` (synthetic data only) | [0007](0007-synthetic-fixtures-only.md) |
| D-49 | `scripts/release-android.sh` (local release build) | [0006](0006-local-only-releases.md) |
| D-53 | `scripts/material-symbols-font.sh` (bundled icon font) | [0008](0008-bundled-material-symbols-font.md) |
| D-72 | `c358d06` | [0009](0009-history-grouping-summary-rows.md) |
| D-73 | `4f434fc` | [0010](0010-deliberate-swipe-delete-history-only.md) |
| D-74 | `096723b` | [0011](0011-scrollable-tag-pill-strip.md) |
| D-75 | `4f434fc` | [0010](0010-deliberate-swipe-delete-history-only.md) |
| D-79 | `ff94348` | [0012](0012-tag-sheet-chip-icons-repeat-label.md) |
| D-80 | `ff94348` | [0012](0012-tag-sheet-chip-icons-repeat-label.md) |
| D-81 | `ff94348`, `48ea604` | [0012](0012-tag-sheet-chip-icons-repeat-label.md) |
| D-82 | `ff94348` | [0012](0012-tag-sheet-chip-icons-repeat-label.md) |
| D-85 | `8b2ff17` | [0013](0013-remove-more-income.md) |
| D-88 | `7d6a345`, `050e738` | [0014](0014-shared-tag-picker-for-history.md) |
| D-89 | `819c648`, `d5564e7` | [0015](0015-where-it-went-grouping-setting.md) |
| D-90 | `336e8b5`, `6e41d61` | [0016](0016-home-calendar-swipe-month.md) |
| D-91 | `725e3b1`, `333b8ab`, `e86e28d`, `760c8f7`, `8b495f2` | [0017](0017-history-month-running-total.md) |
| D-92 | `c82cee5` | [0018](0018-amounts-never-cut.md) |
| D-93 | `741d226`, `c69a2cd`, `2f508fa` | [0019](0019-insights-reports-projection-compare-unusual.md) |
| D-94 | `1eeb91c`, `f3ae57f` | [0016](0016-home-calendar-swipe-month.md) |
| D-95 | `171b9ad` | [0015](0015-where-it-went-grouping-setting.md) |
| D-96 | `32a719d` | [0020](0020-history-month-day-range.md) |
| D-97 | not cited in any commit or tracked file | Not recoverable: no commit names it |
| D-98 | `7a09a6a` | [0021](0021-keyboard-safe-sheets-and-forms.md) |

Commits and tracked files also cite screen IDs (S23a, S29a) and task IDs (T058 in `c358d06`,
T022 in `crates/ffi/jvm-smoke/README.md`, and screenshot file names `tNNN-*.png`) from the same
notes. Not recoverable: the commits say only that S23a is the tag picker sheet and S29a the
History month chart; task IDs name the tests and screenshots they produced.
