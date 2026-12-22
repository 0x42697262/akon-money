# 0014. History bulk Add tags / Remove tags use the shared tag picker (D-88)

- Status: accepted
- Recorded from: `7d6a345`, `050e738` (2026-11-29)

## Context

History's multi-select had its own single-tag dialogs ("Add a tag", "Remove a tag"). The editor
had the searchable tag sheet from ADR 0012. Reason for unifying: not recorded beyond the commit
subjects.

## Decision

- Move the tag picker sheet from `:ui:feature:editor` into `:ui:core` (`7d6a345`), since feature
  modules cannot depend on each other (ADR 0004).
- History bulk Add tags and Remove tags open that shared picker (`050e738`).

## Consequences

- One picker implementation, with its strings (`tag_picker_*`) in `:ui:core`.
- New screenshots: `t088-history-add-tags-picker.png`, `t088-history-remove-tags-picker.png`.
