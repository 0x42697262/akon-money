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

### Automatic pre-migration copy (lands with fix/store-gaps)

Not in the current release. Once fix/store-gaps lands, opening a database whose schema version is
older than the app's first writes a consistent copy next to it:

- The copy is `akon-money.db.pre-v<old version>.bak` in the app's private databases folder.
- Only the newest copy is kept: older `.pre-v*.bak` copies are deleted after a successful copy.
- If the copy fails, the app does not migrate or modify the database; opening it fails instead.
- Restore candidates get no copy (they are already backups).
- The copy lives in app-private storage, so uninstalling deletes it. Both rollback paths below start
  with an uninstall, so it never replaces the manual export above.

## Going back to the previous release

### Same schema version (no migration between the two releases)

1. In the new app, create a backup (above) if you entered data since upgrading.
2. Uninstall the new app. This deletes its data.
3. Install the previous release APK.
4. More → Backup and restore → Restore…, pick the backup, confirm. Restore replaces all data.

### Newer schema version (the new release migrated the database)

The previous release cannot read anything the new release wrote, so only the backup taken
**before** the upgrade can go back.

1. Uninstall the new app. This deletes its data, including anything entered since the upgrade.
2. Install the previous release APK.
3. Restore the pre-upgrade backup (More → Backup and restore → Restore…).
4. Re-enter the expenses added since the upgrade by hand. This is the safe path.

A CSV shortcut exists but needs care:

- Export CSV… always exports **every** expense, so importing the whole file into the restored
  database duplicates everything from before the upgrade. Filter by `id`, not by date:
  1. Before uninstalling, export a CSV from the new app with the `id` column on (it is the first
     column by default).
  2. After restoring, export a CSV from the restored app too and note the largest value in its
     `id` column.
  3. Delete from the new app's CSV every row whose `id` is at or below that number. Expense IDs are
     `AUTOINCREMENT`, so they only grow and are never reused: what is left is exactly what was
     added after the backup. Import ignores the `id` column and other extra columns.
- Edits and deletions made after the upgrade to rows that were already in the backup are not
  carried over; redo them by hand. An older row deleted and brought back with **UNDO** after the
  upgrade gets a new, larger ID, so it survives the filter while the backup still holds the
  original; remove it from the file by hand.
- Import CSV… in the current releases ignores `currency_code`: each row's `amount_minor` is stored
  as the main currency, so a non-main-currency expense comes back with the wrong value. Remove those
  rows from the file and re-enter them by hand. Once fix/store-gaps lands, Import CSV refuses a
  non-main-currency row with a `line N:` error instead of relabeling it; the older release you
  roll back to still relabels.
- The import adds rows all or nothing, so a file it rejects changes nothing.

A backup made by the new release is refused by the older app (unsupported schema version).

## Preview builds

Preview and debug builds use the `.next` application ID and the debug key, so they install next to
the release app and never touch its data. Try a new release there first with a restored backup.
