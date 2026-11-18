# Akon Money

A local-only expense tracker for Android. Multi-currency with an exact main-currency value per
expense (PHP by default), tags grouped by categories, a calculator keypad for fast entry, History
with filters and grouping, Insights with drill-downs, and manual backup/restore and CSV import/export.
No account, no server: everything stays in one SQLite database on the phone.

Built with Kotlin + Jetpack Compose (UI adapted from [Mihon](https://github.com/mihonapp/mihon),
Apache-2.0) on a Rust core (rusqlite + UniFFI). Exchange rates come from the ECB via
[frankfurter.dev](https://frankfurter.dev); only the currency pair and date are sent.

## Build

```sh
nix develop
cd apps/android && ./gradlew verify :app:assembleDebug
scripts/release-android.sh 0.4.1   # signed release APK in dist/ + tag v0.4.1
```

See `AGENTS.md` for the layout, rules and every test command.
