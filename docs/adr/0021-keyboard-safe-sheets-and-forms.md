# 0021. Keep sheets, search lists and forms above the keyboard (D-98)

- Status: accepted
- Recorded from: `7a09a6a` (2026-11-30), merged in `50abd57`

## Context

Reason not recorded; the commit subject says only that sheets, search lists and forms should stay
above the keyboard.

## Decision

- `MainActivity` uses `android:windowSoftInputMode="adjustResize"` (`SoftInputModeTest`).
- `AdaptiveSheet` no longer lets the system fit its window and pads by the system bars and the
  IME insets; `AkonScaffold(keyboardAware = true)` adds the IME inset to the content.
- The Add and Edit forms, the tag picker, the History search and the Tags icon picker use it
  (`KeyboardInsetsTest` in ui/core, editor, history and tags; `d98-tag-picker-keyboard.png`).
