# JVM smoke judge for the UniFFI bindings

`./run.sh` builds `libakon_ffi.so` (unstripped `bindgen` profile), generates the Kotlin bindings,
compiles `Smoke.kt` against them and runs it on the host through JNA. It prints `jvm smoke ok`
or exits non-zero.

- Local only, not in CI. The Android-side check is task T022 (instrumented test on the emulator).
- Needs `kotlinc`: set `KOTLINC_HOME` (default: the Kotlin 2.4.21 Nix store path from the spike).
- Needs `jna-5.19.1.jar` and `kotlinx-coroutines-core-jvm-1.11.0.jar` in `JARS_DIR`
  (default `./jars`, seeded from `/tmp/akon-ffi-spike/jvm` when present). These match `jna` and
  `coroutines` in `apps/android/gradle/libs.versions.toml`; bump them together.
- `--no-format` is required: the bindgen's ktlint step hangs without a terminal.
- `FfiError` variants carry `detail`, not `message`: a field named `message` clashes with
  `Throwable.message` in the generated Kotlin exception classes.
