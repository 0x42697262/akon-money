#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
root=../../..
kotlinc_home="${KOTLINC_HOME:-/nix/store/fl38wyqgd7md6ibhf3m9vbb2pcwyg513-kotlin-2.4.21}"
kotlinc_bin="$kotlinc_home/bin/kotlinc"
kotlin_stdlib="$kotlinc_home/lib/kotlin-stdlib.jar"
jars_dir="${JARS_DIR:-$PWD/jars}"
(cd "$root" && cargo build -q -p ffi --profile bindgen)
(cd "$root" && cargo run -q -p uniffi-bindgen -- generate --no-format \
  --library target/bindgen/libakon_ffi.so --language kotlin --out-dir crates/ffi/jvm-smoke/bindings)
mkdir -p "$jars_dir"
for jar in jna-5.18.1.jar kotlinx-coroutines-core-jvm-1.10.2.jar; do
  [ -f "$jars_dir/$jar" ] || cp "/tmp/akon-ffi-spike/jvm/$jar" "$jars_dir/" 2>/dev/null || true
done
"$kotlinc_bin" bindings/com/wineff/akonmoney/ffi/akon_ffi.kt Smoke.kt \
  -cp "$jars_dir/jna-5.18.1.jar:$jars_dir/kotlinx-coroutines-core-jvm-1.10.2.jar" \
  -d smoke.jar 2>/dev/null
java -Djna.library.path="$root/target/bindgen" \
  -cp "smoke.jar:$kotlin_stdlib:$jars_dir/jna-5.18.1.jar:$jars_dir/kotlinx-coroutines-core-jvm-1.10.2.jar" SmokeKt
