# 0003. Settings live in `app_state` with byte-compatible keys

- Status: accepted
- Amended by: [0029](0029-server-model-e2ee-op-log-sync.md) (`app_state` settings also sync;
  keys and key wraps never go in `app_state`)
- Recorded from: `c5b643a`, `8df26bb` (2026-11-14), `AGENTS.md`, `IncomeRepositoryTest.kt` (A-11)

## Context

The Tauri/Vue app kept user settings in the WebView's `localStorage`. Schema v6 (`c5b643a`,
"mirror localStorage user data into a v6 app_state table") mirrored them into the database.

## Decision

- Settings and other UI state persist as exact strings in the `app_state` table
  (`key`, `version`, `value`, `updated_at`), so backups carry them (`AGENTS.md`).
- Keys and value formats stay byte-compatible with what earlier versions wrote. The naming is
  historically mixed: dotted keys from the old app (`akon-money.categories`,
  `akon-money.modifiableTagIds`, `akon-money.showTransactionIds`) next to
  `akon-money:<name>:v1` keys. They are not renamed.
- A-11 (an assumption ID; its text is not recoverable) is cited by the test
  ``the steps key follows the A-11 naming`` in
  `apps/android/data/src/test/kotlin/com/wineff/akonmoney/data/income/IncomeRepositoryTest.kt`,
  which pins `akon-money:income-steps:v1`. That A-11 means "new keys follow
  `akon-money:<name>:v1`" is inferred from that one test. Reason: not recorded.
- The Repeat shows setting reads a missing or unknown value as First tag (`48ea604`).

## Consequences

- Renaming a key silently wipes the saved value on every device (`AGENTS.md`, "Hard
  constraints" 2).
- A changed meaning keeps the old key and maps old values: the History group key kept its name and
  the old `day` value now reads as None (`c358d06`).
- Restoring a backup restores settings too.
