# Facts

Confirmed facts about third parties and the Android platform that the code relies on. Each fact
was checked against the code and, where marked live, against a real response (checked 2026-12-23).

Facts hold for the code at the commit that last touched this file (`git log -1 -- docs/facts.md`).
To re-check one, open the cited `file:line` or fetch the cited URL again. Line numbers drift; the
file and symbol names are the stable part. Paths are relative to the repo root.

## Frankfurter exchange-rate API

| ID | Fact | Source | Consequence |
|----|------|--------|-------------|
| F-01 | The base URL is `https://api.frankfurter.dev/v1`. | `apps/android/data/src/main/kotlin/com/wineff/akonmoney/data/DataConstants.kt:17` | All rate requests go to this host and nowhere else. |
| F-02 | Request: `GET {base}/{yyyy-MM-dd}?base={FROM}&symbols={TO}`, with one symbol per call and URL-encoded codes. | `apps/android/data/src/main/kotlin/com/wineff/akonmoney/data/rates/RateSource.kt:52,60` | Each (currency, date) pair costs one HTTP call. |
| F-03 | The response is JSON `{"amount":1.0,"base":"USD","date":"2025-04-15","rates":{"PHP":56.991}}`. The parser reads only `date` and `rates.<TO>`. | `RateSource.kt:33-45`, `DataConstants.kt:23-24`; live `curl https://api.frankfurter.dev/v1/2025-04-15?base=USD&symbols=PHP` | The rate is kept as the JSON number's literal text (`JsonPrimitive.content`), not as a double. A missing field or a bad date throws `DomainError.Network`. |
| F-04 | For a date with no ECB fix (weekend or holiday), Frankfurter returns the nearest earlier published date in `date`. | Live: `.../v1/2025-04-19?...` returned `"date":"2025-04-17"` | `RateRules.originOf` compares the requested and published dates (`RateSource.kt:26-30`). |
| F-05 | Rate origin rule: if published ≥ requested, or requested < today, the origin is `Ecb`. Otherwise (today or a future date, published earlier) it is `EcbProvisional`. | `RateSource.kt:26-30` | Rates for today stay provisional until a later official fix replaces them. |
| F-06 | The date sent is the expense's own date from the editor draft. | `apps/android/ui/feature/editor/src/main/kotlin/com/wineff/akonmoney/ui/feature/editor/DraftViewModel.kt:201,242` | Each expense is converted at the rate for its own date. |
| F-07 | The connect timeout is 10,000 ms and the read timeout is 10,000 ms. | `DataConstants.kt:18-19`, `RateSource.kt:65-66` | Each connect attempt and each wait between reads is limited to 10 s. DNS lookup has no timeout, a host with several addresses is tried one by one, and `refreshProvisional` fetches one rate after another, so the total time is not capped. |
| F-08 | Headers: only `Accept: application/json` is set. No User-Agent is set in code, so `HttpURLConnection` sends the platform default. | `DataConstants.kt:21-22`, `RateSource.kt:67` | None beyond what F-12 describes. |
| F-09 | Errors: a non-200 status becomes `IOException("HTTP n")`. Any `IOException` becomes `DomainError.Network`. There is no retry. | `RateSource.kt:53-57,69` | `fetchOrNull` swallows `Network` and returns null (`apps/android/data/src/main/kotlin/com/wineff/akonmoney/data/currency/CurrencyRepositoryImpl.kt:124-133`). |
| F-10 | Offline or on failure: if a rate is cached for that day, it is used. A cached provisional rate is refetched first but kept if the fetch fails. With no cache, the result is `NeedsManualRate`, hinted with the latest stored rate. | `CurrencyRepositoryImpl.kt:105-122` | The user enters a rate manually (`RateOrigin.Manual`, `CurrencyRepositoryImpl.kt:41-45`). |
| F-11 | Network calls happen only when the `akon-money:online-rates:v1` setting is on (default `true`) and both currencies have `online_rates` (30 currencies do). | `CurrencyRepositoryImpl.kt:125,135-137`; `apps/android/data/src/main/kotlin/com/wineff/akonmoney/data/preferences/PreferenceCodec.kt:51`; `apps/android/domain/src/main/kotlin/com/wineff/akonmoney/domain/preferences/Preferences.kt:119`; `crates/store/src/currency.rs:6-17,86-87` | Turning the setting off makes the app fully offline. Other currencies always need manual rates. |
| F-12 | Data that leaves the device: the two currency codes and one date in the URL, plus the device IP address and default HTTP headers. No amounts, notes, or tags are sent. | `RateSource.kt:52-70` | Nothing else is sent, so no other personal data leaves the device. |
| F-13 | Provisional rates are refreshed when `MainActivity.onStart` runs, at most once per day per app process (the last start time is kept in memory only), with one run at a time. Failures are ignored until the next allowed run. Only `Ecb` (official) results are applied. | `apps/android/app/src/main/kotlin/com/wineff/akonmoney/MainActivity.kt:33-36`; `apps/android/domain/src/main/kotlin/com/wineff/akonmoney/domain/currency/ProvisionalRateRefresher.kt:17-35`; `CurrencyRepositoryImpl.kt:47-62` | Provisional expenses get the official fix on a later app start. |
| F-14 | Live check: USD→PHP for 2025-04-15 returns rate > 0 with `date` 2025-04-15. | `apps/android/data/src/androidTest/kotlin/com/wineff/akonmoney/data/FrankfurterLiveTest.kt:46-66` (needs a device with network) | This guards F-02 and F-03 against API drift. |
| F-15 | The `/v1` responses carry `Deprecation: @1779103800` (2026-05-18 UTC) and `Link: <https://api.frankfurter.dev/v2/rates>; rel="successor-version"`. | Live `curl -i` of the F-03 URL | `/v1` still answers 200 today, but a move to `/v2` should be planned. The code does not handle this yet. |

## Android Storage Access Framework (SAF)

| ID | Fact | Source | Consequence |
|----|------|--------|-------------|
| F-16 | Backup export uses `ActivityResultContracts.CreateDocument("application/vnd.sqlite3")` with the default name `akon-money-backup-….db`. | `apps/android/ui/feature/backup/src/main/kotlin/com/wineff/akonmoney/ui/feature/backup/BackupScreen.kt:31`; `BackupConstants.kt:5-6,9` | The user picks the location. The app needs no storage permission. |
| F-17 | CSV export uses `CreateDocument("text/csv")` with the default name `akon-money-….csv`. | `BackupScreen.kt:39`; `BackupConstants.kt:7-8,10` | Same as F-16. |
| F-18 | Restore and CSV import use `OpenDocument()` with the MIME filter `*/*`. The Home empty-state restore uses the same contract. | `BackupScreen.kt:35,43,56,59`; `BackupConstants.kt:11`; `apps/android/ui/feature/home/src/main/kotlin/com/wineff/akonmoney/ui/feature/home/HomeScreen.kt:37` | The picker shows every file, and validation happens after the pick. |
| F-19 | Debug log export uses `CreateDocument("text/plain")`. | `apps/android/ui/feature/settings/src/main/kotlin/com/wineff/akonmoney/ui/feature/settings/SettingsScreens.kt:149`; `SettingsViewModel.kt:163` | Same as F-16. |
| F-20 | Content URIs are read with `ContentResolver.openInputStream(uri)` and written with `openOutputStream(uri, "wt")` (write and truncate). A null stream becomes `FileNotFoundException`. | `apps/android/data/src/main/kotlin/com/wineff/akonmoney/data/backup/BackupRepositoryImpl.kt:29-36`; `DataConstants.kt:12` | Mode `wt` asks the document provider to truncate, so overwriting an existing document should not leave stale tail bytes; whether truncation happens depends on the provider. `openFileDescriptor` is not used. |
| F-21 | No persistable URI permission is taken: there is no `takePersistableUriPermission` call anywhere in `apps/android`. | grep over `apps/android` (no matches) | URIs live only in memory for the current process and are never saved. Restore reads the URI twice: once to validate after the pick (`BackupViewModel.onRestorePicked`) and again after the user confirms (`confirmRestore`). |
| F-22 | SQLite needs a real file path, so a picked backup is first copied to a temp file `akon-money-*.db` in `cacheDir`. Validation and restore run on that copy, which is then deleted along with its `-wal`, `-shm`, and `-journal` files. | `BackupRepositoryImpl.kt:45-56,106-131`; `DataConstants.kt:9-10,13`; `apps/android/data/src/main/kotlin/com/wineff/akonmoney/data/DataLayer.kt:67` | The picked file itself is never opened by SQLite or modified. |
| F-23 | Backup export writes a snapshot to a temp file in `cacheDir`, then copies its bytes into the SAF document. | `BackupRepositoryImpl.kt:58-71` | The temp file is deleted in `finally`. |
| F-24 | CSV import reads the whole document into memory as bytes. CSV export writes the bytes directly to the document, with no temp file. | `BackupRepositoryImpl.kt:77-104` | No temp file is used for CSV. |

## SQLite (crates/store via rusqlite)

| ID | Fact | Source | Consequence |
|----|------|--------|-------------|
| F-25 | rusqlite 0.32 with `bundled` (the store also enables `backup`). | `crates/store/Cargo.toml:7`; `crates/ffi/Cargo.toml:14` | The app ships its own SQLite build instead of using the system copy. |
| F-26 | On open: `PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON;` | `crates/store/src/db.rs:14` | The live DB has `-wal` and `-shm` side files. `stats` adds `-wal` to the reported size (`crates/store/src/read/backup.rs:12-18`). |
| F-27 | `user_version` holds the schema version (7). Migrations run `if version < n`, and an open fails if the version is newer than 7. | `crates/store/src/db.rs:9,20-50` | Data from a newer app version is refused instead of being changed. |
| F-28 | There is no `busy_timeout` or `synchronous` pragma, so SQLite defaults apply. One `Connection` sits behind a `Mutex` in the FFI `Store`. | grep over `crates/store/src`, `crates/ffi/src`; `crates/ffi/src/store_object.rs:1,27` | No cross-connection locking is expected. |
| F-29 | Backup snapshot uses the SQLite Online Backup API (`conn.backup(Main, dest)`), not `VACUUM INTO`. The destination file is removed first. | `crates/store/src/read/backup.rs:28-32`; `crates/ffi/src/store_object.rs:246-249` | You get a consistent copy that includes WAL content, without closing the live DB. |
| F-30 | Validation opens the candidate read-only. It runs `PRAGMA quick_check` (expects `ok`) and `PRAGMA foreign_key_check` (expects no rows), requires `user_version` in 1..=7, and requires the `expenses`, `tags`, and `expense_tags` tables. | `crates/store/src/read/backup.rs:36-61,107-138` | Corrupt or foreign files are rejected before any change. |
| F-31 | Restore: validate → `db::open` the temp copy (migrates it to v7) → validate all current columns → Online Backup API copies it over the live DB (128 pages per step, 10 ms pause). | `crates/store/src/write/backup.rs:8-22`; `crates/store/src/read/backup.rs:86-105` | v5 and v6 backups restore as v7, and the live connection stays open. |

## Android platform and build config

| ID | Fact | Source | Consequence |
|----|------|--------|-------------|
| F-32 | `allowBackup="false"` and `fullBackupContent="false"`. | `apps/android/app/src/main/AndroidManifest.xml:6,8` | Android auto-backup is off, so the app's own `.db` export is the only backup path. |
| F-33 | `data_extraction_rules.xml` excludes root, file, database, sharedpref, and external from both cloud backup and device transfer. | `apps/android/app/src/main/res/xml/data_extraction_rules.xml:3-17`; `AndroidManifest.xml:7` | Cloud backup and device transfer carry none of the app's data. |
| F-34 | The only permission the source manifests request is `INTERNET`, declared in `:data`. The merged manifest also carries `<applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, added by androidx.core. | `apps/android/data/src/main/AndroidManifest.xml:4`; `apps/android/app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml` (build output of `:app:processDebugMainManifest`) | `INTERNET` is used only for Frankfurter. No storage permission is needed (SAF). |
| F-35 | `compileSdk` 37, `targetSdk` 36, `minSdk` 26. | `apps/android/gradle/libs.versions.toml:23-25`; `apps/android/app/build.gradle.kts:45-58` | The minimum is Android 8.0. |
| F-36 | `versionCode` = major·1,000,000 + minor·1,000 + patch, from `-Pakon.version` (default `0.4.0`). Anything other than `X.Y.Z` fails the build. | `apps/android/app/build.gradle.kts:8-17,61-62` | 0.4.1 → 4001, so each release installs over the previous one. |
| F-37 | `applicationId` is `com.wineff.akonmoney`. The debug and preview builds add `.next` and use the debug key. Release is minified. | `apps/android/app/build.gradle.kts:52,81-96` | `.next` builds install side by side with the release build. |
| F-38 | The DB file is `akon-money.db` at `context.getDatabasePath`. The debug log lives in `filesDir`. | `DataConstants.kt:4`; `DataLayer.kt:43-44,74` | Both are in app-private storage and excluded by F-32 and F-33. |
