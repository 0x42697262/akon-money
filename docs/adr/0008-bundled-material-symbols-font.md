# 0008. Bundled Material Symbols icon font for tag icons (D-53)

- Status: accepted
- Recorded from: `b85db60`, `c804b02` (2026-11-17), `scripts/material-symbols-font.sh`

## Context

Tags got a searchable icon picker (`b85db60`). Reason for bundling a font instead of vector
drawables: not recorded.

## Decision

- `:ui:core` bundles a static instance of Material Symbols Outlined (FILL 0, wght 400, GRAD 0,
  opsz 24), subset to every codepoint in the official `.codepoints` list, plus that list as the
  name → codepoint table read at runtime (`scripts/material-symbols-font.sh`).
- The font comes from `google/material-design-icons` (Apache-2.0) and is regenerated only with
  that script.

## Consequences

- Any Material Symbols name can be stored as a tag icon without adding drawables.
- The APK carries the font and the codepoint table
  (`apps/android/ui/core/src/main/res/font/`, `res/raw/`).
