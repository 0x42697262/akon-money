# 0004. Mihon screen pattern and Voyager navigation

- Status: accepted
- Recorded from: `1ef4947`, `0155d53`, `33b5690`, `40aac55` (2026-11-15), `AGENTS.md`

## Context

The Compose UI is adapted from Mihon (Apache-2.0, `README.md`). Reason for choosing Mihon as the
UI base and Voyager as the navigator: not recorded.

## Decision

- `:ui:core` carries the Mihon theme presets, components and the settings preference DSL
  (`1ef4947`).
- Each screen is `XScreen` (stateful) + `XContent` (stateless, previewable) + `XViewModel`
  exposing `StateFlow<XState>`. One-shot events go through a Channel, dialogs are a sealed state
  field, and drafts and selections live in `SavedStateHandle` (`AGENTS.md`, `40aac55`).
- Navigation uses Voyager (`cafe.adriel.voyager`, `apps/android/gradle/libs.versions.toml`): a tab
  shell in `:app` (`33b5690`) and Route keys in `:ui:core`.
- Feature modules depend only on `:ui:core` and `:domain`, never on each other, `:data` or
  `:core:ffi`. Konsist enforces this (`apps/android/konsist`).

## Consequences

- Files adapted from Mihon carry the two-line Mihon attribution header, the only comment allowed
  in Kotlin.
- Features reach each other only through Route keys, so a feature can be built and tested alone.
- Screen state survives process death through `SavedStateHandle` (`40aac55`, `6c04cb1`).
