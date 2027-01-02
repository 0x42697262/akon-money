# Which `app_state` keys sync

- Status: inventory for [ADR 0029](adr/0029-server-model-e2ee-op-log-sync.md), read from the code on
  2026-12-25. Nothing syncs yet.
- The owner's rule (proposal §8.3): **every synced entity and every `app_state` setting syncs**,
  except the device-only keys: the three the owner chose on 2026-12-25 (proposal §9, A5) and the
  sync schedule (v0.8.2), the scan reader (0.9.0) and the Add button style (0.10.0). This file
  lists every key the code reads or writes.
- Found with `rg -o '"akon-money[.:][^"]*"' crates apps` (the Kotlin keys are the constants in
  `PreferenceKeys`, `apps/android/data/src/main/kotlin/com/wineff/akonmoney/data/preferences/PreferenceCodec.kt`),
  plus the old Tauri app's keys from `git grep` at `e03f012~1`.
- How a key syncs: one `setting` entity per key, its value copied as the exact string
  (`docs/sync-protocol.md` §7.6), so keys and formats stay byte-compatible (Hard constraint 2).
- Keys, wraps, tokens and the recovery key are never in `app_state` (`docs/sync-protocol.md`
  §14.7).

## Device-only keys (decided 2026-12-25; the sync schedule added in v0.8.2, the Add button style in 0.10.0)

These never sync; each device keeps its own value (`DEVICE_ONLY_KEYS`,
`docs/sync-protocol.md` §7.6):

| Key | Holds | Why device-only |
|---|---|---|
| `akon-money:home-last-page:v1` | the last Home page viewed | navigation state; syncing it would move the other device's start page |
| `akon-money:history-last-page:v1` | the last History page viewed | same |
| `akon-money:dynamic-color:v1` | wallpaper colors (Android 12+) | depends on each device's wallpaper and Android version |
| `akon-money:sync-schedule:v1` | this device's sync schedule (Settings → General → Sync) | each phone decides when it may use its network and battery; syncing it would change the other phone's background checks |
| `akon-money:usually-next-dismissals:v1` | "Usually next" (0.13.0, ADR 0035): the dismissed predictions, one record per predicted member, a compact JSON list, the latest first: `[{"member":"<16 hex>","date":"YYYY-MM-DD","streak":1}]` (the member's last dismissal day, when it is hidden, and its dismissals in a row up to 3, when it stops); at most 32 records and 8 KiB; anything else reads as no dismissals | Rust | | yes |
| `akon-money:scan-reader:v1` | Scanning: the text reader | speed and memory differ by phone |
| `akon-money:add-button-style:v1` | what the Add button opens (Settings → General → Add button opens), 0.10.0 | a per-phone habit, like the screen size it is used on |
| `akon-money:scan-progress-detail:v1` | Scanning: how much the Reading screen shows (Settings → Scanning → Progress detail), 0.14.0 | a per-phone choice, like the text reader; the Technical numbers describe this phone |
| `akon-money:scan-review-layout:v1` | Scanning: how a review of several photos is laid out (Settings → Scanning → Review of several photos), 0.14.0 | a per-phone habit that depends on the screen size |

The sync schedule is new in v0.8.2, the Add button style in 0.10.0 and the two scan display keys
in 0.14.0, so no device ever captured any of them before it became device-only. An
older app does not know the key: it never writes it, and if a newer backup restored on it sends the
key anyway, newer devices record that op as seen and do not apply it (`docs/sync-protocol.md` §7.6).

Everything else syncs, including the ones flagged as doubtful in the first draft: `theme-mode`,
`theme-preset`, `pure-black`, `online-rates`, and the remembered view selections
(`insights-period`, `dashboard:filter`, `compare-period`, `insights-monthly-range`).

## Every key

"Tag ids" means the value holds tag numbers (`tags.id`). Tag numbers are synced and the same on
every device (decided 2026-12-25), so these values sync as their exact strings like every other key
(`docs/sync-protocol.md` §7.4).

| Key | Holds | Written by | Tag ids | Sync |
|---|---|---|---|---|
| `akon-money.showTransactionIds` | show expense ids | Kotlin | | yes (expense ids stay local and may differ per device) |
| `akon-money.modifiableTagIds` | allow editing tag ids | Kotlin | | yes (tag numbers are synced) |
| `akon-money.categories` | the category names | Kotlin; Rust writes the default order once when it creates a new database (ADR 0033) | | yes (a join does not count the untouched default order as data) |
| `akon-money:income:v1` | income before and now | Kotlin | | yes |
| `akon-money:income-steps:v1` | income steps | Kotlin | | yes |
| `akon-money:metrics:projection-method:v1` | the projection method | Kotlin | | yes |
| `akon-money:metrics:projection-store:v1` | saved projections (a list) | Kotlin | | yes (list, see below) |
| `akon-money:metrics:compare-tags:v1` | Compare tags selection | Kotlin | yes | yes |
| `akon-money:metrics:saved-scenarios:v1` | the old saved what-ifs (categories by name) | Rust | | yes (list, see below) |
| `akon-money:compare-period:v1` | Compare period | Kotlin | | yes (view selection) |
| `akon-money:dashboard:filter:v1` | Insights filter (preset, from, to, group by) | Kotlin | | yes (view selection) |
| `akon-money:main-currency:v1` | the main currency | Rust (rebase) | | yes, with the rebase rule (`docs/sync-protocol.md` §7.5) |
| `akon-money:theme-mode:v1` | theme mode | Kotlin | | yes |
| `akon-money:theme-preset:v1` | theme preset | Kotlin | | yes |
| `akon-money:pure-black:v1` | pure black | Kotlin | | yes |
| `akon-money:dynamic-color:v1` | dynamic color | Kotlin | | **no: device-only** |
| `akon-money:home-start-page:v1` | Home start page, or `last-viewed` | Kotlin | | yes |
| `akon-money:history-start-page:v1` | History start page, or `last-viewed` | Kotlin | | yes |
| `akon-money:home-last-page:v1` | last Home page | Kotlin | | **no: device-only** |
| `akon-money:history-last-page:v1` | last History page | Kotlin | | **no: device-only** |
| `akon-money:online-rates:v1` | online rates on or off | Kotlin | | yes |
| `akon-money:add-currencies:v1` | currencies offered in the Add sheet | Kotlin | | yes |
| `akon-money:tag-order:v1` | tag order | Kotlin | yes | yes (list, see below) |
| `akon-money:unusual-day-factor:v1` | Unusual spending factor | Kotlin | | yes |
| `akon-money:unusual-day-max:v1` | Unusual spending days per month | Kotlin | | yes |
| `akon-money:week-start:v1` | first day of the week | Kotlin | | yes |
| `akon-money:most-used-tags:v1` | how many most-used tags to show (a count) | Kotlin | | yes |
| `akon-money:insights-period:v1` | Insights period | Kotlin | | yes (view selection) |
| `akon-money:insights-monthly-range:v1` | monthly totals range | Kotlin | | yes (view selection) |
| `akon-money:swipe-delete:v1` | swipe-to-delete setting | Kotlin | | yes |
| `akon-money:tag-icons:v1` | tag id → icon name | Kotlin | yes | yes (map, see below) |
| `akon-money:row-style:v1` | row style | Kotlin | | yes |
| `akon-money:tag-icons-mode:v1` | where tag icons show | Kotlin | | yes |
| `akon-money:empty-note-mode:v1` | what an empty note shows | Kotlin | | yes |
| `akon-money:empty-note-text:v1` | the empty note text | Kotlin | | yes |
| `akon-money:history-group:v1` | History grouping | Kotlin | | yes |
| `akon-money:header-tap-filter:v1` | header tap filters | Kotlin | | yes |
| `akon-money:repeat-label:v1` | Repeat shows | Kotlin | | yes |
| `akon-money:chart-select-mode:v1` | chart selection mode | Kotlin | | yes |
| `akon-money:breakdown-group:v1` | Breakdown grouping | Kotlin | | yes |
| `akon-money:recent-colors:v1` | recently used colors | Kotlin | | yes (list, see below) |
| `akon-money:momentum:settings:v1` | Momentum settings (`excluded_tag_ids`) | Kotlin | yes | yes |
| `akon-money:impulse:settings:v1` | Impulse settings (`tag_ids`) | Kotlin | yes | yes |
| `akon-money:scenarios:settings:v1` | Scenarios settings | Kotlin | | yes |
| `akon-money:scan-suggest-tags:v1` | Scanning: suggest tags from history (`true`/`false`, default on) | Kotlin | | yes |
| `akon-money:payee-tag-mode:v1` | Settings → Tags: suggested tags from a payee, for Scan and the editor: `usual` (the default), `most-used` or `most-common-set`; any other value reads as `usual` | Kotlin | | yes |
| `akon-money:csv-presets:v1` | saved CSV export presets, 0.13.0 (a JSON array of `{"version":1,"name","columns":[{"key","header"}],"amounts_divided","date_only","tags_as_ids","separator"}`; keys are the CSV header names, separators `comma`, `semicolon` or `tab`; a value that is not an array reads as no presets, a broken preset is not shown, unknown fields are ignored, and saving or deleting one preset keeps every other entry as stored, including one from a newer app, ADR 0036) | Kotlin | | yes (list, see below) |
| `akon-money:scan-reader:v1` | Scanning: the text reader (`auto`, `small` or `tiny`), a per-phone choice (speed and memory differ by phone) | Kotlin | | **no: device-only** |
| `akon-money:sync-schedule:v1` | sync schedule (`{"sync_on_open":…,"background_check":…,"upload_after_edit":…,"mobile_data":…,"only_while_charging":…}`) | Kotlin | | **no: device-only** |
| `akon-money:add-button-style:v1` | what the Add button opens: `sheet` (the default) or `speed-dial`; any other value reads as `sheet` | Kotlin | | **no: device-only** |
| `akon-money:scan-progress-detail:v1` | Scanning: the Reading screen's detail, `minimal`, `standard`, `detailed` (the default) or `technical`; any other value reads as `detailed` (ADR 0037) | Kotlin | | **no: device-only** |
| `akon-money:scan-review-layout:v1` | Scanning: the review of several photos, `sections` (the default) or `tabs`; any other value reads as `sections` (ADR 0037) | Kotlin | | **no: device-only** |

**Left by the old Tauri app, no longer read** (they can still sit in an upgraded phone's
`app_state` and in its backups): `akon-money:metrics:impulse-threshold:v1` and
`akon-money:metrics:impulse-cats:v1`. Sync: yes, copied unchanged like any key the app does not
know. The Tauri app never mirrored `akon-money:expenses:v2` into `app_state`.

**Not in `app_state`, so not synced:** the debug-log switch is the file `debug-log.enabled` and the
log is `debug.log` (`DataConstants`); both stay on the device.

## Merge caveat: lists and maps

A key is one entity, so two devices that change the same key offline keep only the later value.
For most keys that is the expected result. For values that are lists or maps both devices add to
(`tag-icons`, `tag-order`, `metrics:projection-store`, `metrics:saved-scenarios`, `recent-colors`),
a concurrent change on the other device is lost. A single person rarely does that on two devices at
once; finer merges for these keys can be added later as a new `format_version`.

**Cross-entity writes.** Renaming a tag also rewrites the old name in
`akon-money:metrics:saved-scenarios:v1` (`crates/store/src/write/tags.rs`), in the same
transaction, so both changes are captured as ops together. A concurrent edit of the saved what-ifs
on another device can win by HLC and keep the old name there. Tag renumbers and merged tags
rewrite only the settings the renumbering device wrote itself (`docs/sync-protocol.md` §7.4).
