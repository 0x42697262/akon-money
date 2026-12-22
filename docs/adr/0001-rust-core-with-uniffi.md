# 0001. Rust core exposed to Kotlin through UniFFI

- Status: accepted
- Recorded from: `1ad19e5`, `e3ffd18`, `9975113`, `7d7e2d3`, `e03f012` (2026-11-14 to 2026-11-17)

## Context

The previous app was Tauri + Vue. Its persistence layer was already Rust (`crates/store`, called by
`src-tauri`; both split into command and query modules in `46d2432` and `aa84f50`), while the
analytics engines were TypeScript.
The app was rewritten as a native Kotlin + Jetpack Compose app. Reason for keeping a Rust core
instead of rewriting it in Kotlin: not recorded.

## Decision

- Persistence and domain rules live in `crates/store` (rusqlite, SQLite).
- The report engines were ported from TypeScript to Rust in `crates/analytics` (`77dc7ca`,
  `e3ffd18`, then the extended engines on 2026-11-17). The frozen outputs of the TypeScript
  engines (`tests/fixtures/goldens/`) judge the port (`crates/analytics/tests/goldens.rs`).
- Engines written new in Rust have no TypeScript golden. For example, the Insights overview and
  Home month pace (`53d6c71`) are checked by exact-value unit tests in
  `crates/analytics/src/overview.rs` and by shape assertions on the fixture in `goldens.rs`.
- `crates/ffi` is a thin UniFFI facade: one `Store` object, records, a few stateless
  exported functions (for example `evaluate_amount`, `currencies`, `inspect_backup`), and a single
  error type
  `FfiError` (`Validation`, `NotFound`, `Storage`), each variant carrying `detail`
  (`crates/ffi/src/error.rs`). It holds no rules of its own.
- All money math (conversion, rounding, rebase, arithmetic expressions) stays in Rust. Kotlin only
  formats (`AGENTS.md`, "Architecture rules").
- The bindgen binary is its own crate (`crates/uniffi-bindgen`) so it stays out of the Android
  `.so`. Gradle builds `libakon_ffi.so` with cargo-ndk in `:core:ffi` (`7d7e2d3`).
- Only `:data` imports `com.wineff.akonmoney.ffi.*`; Konsist enforces it.

## Consequences

- Any change to the UniFFI surface regenerates the Kotlin bindings and breaks `:data`'s fake
  stores until they follow (see `534bb0e`, `220c566`).
- `FfiError` uses `detail`, not `message`: a field named `message` clashes with
  `Throwable.message` in the generated Kotlin exception classes (`crates/ffi/jvm-smoke/README.md`).
- The bindings can be checked on the host JVM with `crates/ffi/jvm-smoke/run.sh` (local only).
- Every Android build compiles Rust for each requested ABI; `akon.abis` in
  `apps/android/gradle.properties` limits that to x86_64 by default.
