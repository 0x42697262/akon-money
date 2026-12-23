# Rollback

How to go back to the previous release without losing data.

## Why there is no "just install the old APK"

- **Android blocks downgrades.** A release installs over the previous one only with the same key
  and a higher versionCode (major·10⁶ + minor·10³ + patch, `apps/android/app/build.gradle.kts`).
  Installing an older APK over a newer one fails.
- **Uninstalling wipes the data.** The app opts out of Android backups (`android:allowBackup="false"`,
  `fullBackupContent="false"`, and data extraction rules that exclude everything, in
  `apps/android/app/src/main/AndroidManifest.xml`). The database is
  `akon-money.db` in the app's private database directory; nothing outside the app keeps a copy.
- **Migrations only go forward.** On open, `crates/store/src/db.rs` (`migrate`) upgrades the
  database to `SCHEMA_VERSION` and refuses a database whose `user_version` is newer
  ("database schema version N is newer than supported version M").
- **An older app refuses a newer backup.** Restore checks the file first
  (`crates/store/src/read/backup.rs`, `validate_db_file`): any `user_version` outside
  1..`SCHEMA_VERSION` fails with "invalid backup: unsupported schema version N". Older backups
  (v5, v6) are accepted and migrated on a temporary copy before they replace the live data.

## Before every upgrade

1. Open More → Backup and restore → Create backup, and save the `.db` file outside the app (for
   example Downloads).
2. Note the schema version shown on the Database line (`… · schema vN`).
3. Install the new APK over the old one.

### Automatic pre-migration copy

Releases built from this code onward: opening a database whose schema version is older than the
app's first writes a consistent copy next to it:

- The copy is `akon-money.db.pre-v<old version>.bak` in the app's private databases folder.
- Only the newest copy is kept: after a successful copy, older copies named exactly
  `akon-money.db.pre-v<number>.bak` are deleted. Other files (any other name, directories, links)
  are left alone.
- If the copy fails, the app does not migrate or modify the database; opening it fails instead.
- Restore candidates get no copy (they are already backups).
- The copy lives in app-private storage, so uninstalling deletes it. Both rollback paths below
  uninstall the new app, so it never replaces the manual export above.

## Going back to the previous release

### Same schema version (no migration between the two releases)

1. In the new app, create a backup (above) if you entered data since upgrading.
2. Uninstall the new app. This deletes its data.
3. Install the previous release APK.
4. More → Backup and restore → Restore…, pick the backup, confirm. Restore replaces all data.

### Newer schema version (the new release migrated the database)

The previous release cannot read anything the new release wrote, so only the backup taken
**before** the upgrade can go back.

1. In the new app, Export CSV… (keep the `id` column on; it is the first column by default) and
   save the file outside the app (for example Downloads). It is the only copy of what you entered
   since the upgrade, and the CSV shortcut below needs it.
2. Uninstall the new app. This deletes its data, including anything entered since the upgrade.
3. Install the previous release APK.
4. Restore the pre-upgrade backup (More → Backup and restore → Restore…).
5. Re-enter the expenses added since the upgrade by hand, reading them from the CSV from step 1.
   This is the safe path.

A CSV shortcut exists but needs care:

- Export CSV… always exports **every** expense, so importing the whole file into the restored
  database duplicates everything from before the upgrade. Filter by `id`, not by date:
  1. Use the CSV from step 1 (exported before uninstalling).
  2. In the restored app, export a CSV too and note the largest value in its `id` column.
  3. Delete from the step 1 CSV every row whose `id` is at or below that number. Expense IDs are
     `AUTOINCREMENT`, so they only grow: what is left is exactly what was added after the backup.
     Import ignores the `id` column and other extra columns.
  4. In the restored app, Import CSV… the filtered file.
- Exception: if you restored a `.db` backup in the new app after the upgrade, that restore
  replaced the ID counter (`sqlite_sequence`), so IDs can repeat and the filter can drop new rows.
  Use the safe path instead.
- Edits and deletions made after the upgrade to rows that were already in the backup are not
  carried over; redo them by hand.
- An older row deleted and brought back with **UNDO** after the upgrade gets a new, larger ID, so
  it survives the filter while the backup still holds the original. Recognize it by its date,
  amount, tags and note, which match a row already in the backup, and remove it from the file.
- Non-main-currency rows depend on the release you went back to:
  - Releases before multi-currency support ignore `currency_code` on Import CSV…: each row's
    `amount_minor` is stored as the main currency, so a non-main-currency expense comes back with
    the wrong value. Remove those rows from the file and re-enter them by hand.
  - Releases with multi-currency support but without the CSV rate columns refuse a
    non-main-currency row with a `line N:` error instead of relabeling it, and the whole import
    changes nothing. Remove those rows from the file and re-enter them by hand.
  - Releases with the CSV rate columns (`exchange_rate`, `rate_source`, `rate_date`,
    `main_amount_minor`, `main_currency_code`, exported by default) import a non-main-currency row
    with its own rate and the same main amount, so it comes back unchanged. Keep those columns on
    in step 1, and keep `currency_code` on too. The restored app must have the same main currency
    as the exporting app; otherwise the import is refused, and you change the main currency first
    or re-enter the rows.
- The import adds rows all or nothing, so a file it rejects changes nothing.

A backup made by the new release is refused by the older app (unsupported schema version).

## Old backups with dates the app can't read

Tauri-era backups and backups from v0.4.1/v0.4.2 can hold a `spent_at` from a hand-edited CSV
whose year is outside 0000–9999 (`+12026-07-08`, `-0001-01-01`, or an instant such as
`9999-12-31T23:00:00-05:00` whose UTC year is 10000). Restore accepts such a backup:

- Only an unambiguous bare date is rewritten during the restore: a year written with a `+` sign
  or extra leading zeros that is 0000–9999 without them (`+02026-07-08` → `2026-07-08`). The debug
  log records `restore_dates_repaired count=N` (no values). The rewrite happens on the temporary
  copy before it replaces the live data, so the backup file itself is never changed.
- Every other such row keeps its stored text and shows under More → **Needs a date**, where you
  pick its day. Until then History, Home, Insights and the rebase leave it out; CSV export keeps it
  with its stored text.
- Changing the main currency is refused while a foreign-currency row still needs a date. Set the
  dates first.
- Going back to v0.4.x with a backup that still holds such a row: v0.4.x restores it, but its
  screens fail on that row, as they did before. Set every date in this release, take a new
  backup, and use that one. A CSV with such a row's stored text is refused by Import CSV… in every
  release (`spent_at` years must be 0000–9999), so remove or fix those rows in the file first.

## Preview builds

Preview and debug builds use the `.next` application ID and the debug key, so they install next to
the release app and never touch its data. Try a new release there first with a restored backup.
