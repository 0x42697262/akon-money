#!/usr/bin/env bash
# Regenerates the bundled Material Symbols Outlined icon font (D-53) for :ui:core.
# Source: https://github.com/google/material-design-icons (variablefont/, Apache-2.0).
# Output: a static instance (FILL 0, wght 400, GRAD 0, opsz 24) subset to every codepoint in the
# official .codepoints list, plus that list as the name -> codepoint table read at runtime.
# Usage: scripts/material-symbols-font.sh [git ref]   (default master)
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
ref="${1:-master}"
res_dir="$repo_root/apps/android/ui/core/src/main/res"
font_out="$res_dir/font/material_symbols_outlined.ttf"
table_out="$res_dir/raw/material_symbols_codepoints.txt"
base="https://github.com/google/material-design-icons/raw/$ref/variablefont"
name='MaterialSymbolsOutlined%5BFILL,GRAD,opsz,wght%5D'

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

curl -fsSL -o "$work/variable.ttf" "$base/$name.ttf"
curl -fsSL -o "$work/font.codepoints" "$base/$name.codepoints"

awk '{ print "U+" $2 }' "$work/font.codepoints" | sort -u > "$work/unicodes.txt"

fonttools() {
  nix --extra-experimental-features 'nix-command flakes' shell nixpkgs#python3Packages.fonttools \
    --command fonttools "$@"
}

fonttools varLib.instancer "$work/variable.ttf" FILL=0 wght=400 GRAD=0 opsz=24 \
  --static --output "$work/static.ttf"

fonttools subset "$work/static.ttf" \
  --unicodes-file="$work/unicodes.txt" \
  --layout-features='' \
  --no-hinting \
  --name-IDs='*' \
  --notdef-outline \
  --output-file="$work/subset.ttf"

mkdir -p "$(dirname "$font_out")" "$(dirname "$table_out")"
cp "$work/subset.ttf" "$font_out"
cp "$work/font.codepoints" "$table_out"

echo "font:  $font_out ($(stat -c %s "$font_out") bytes)"
echo "table: $table_out ($(wc -l < "$table_out") names)"
