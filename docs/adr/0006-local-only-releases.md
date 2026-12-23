# 0006. Local-only signed releases (D-49)

- Status: accepted; superseded in part by [0022](0022-release-apk-from-github-actions.md) (the
  release APK is now built in GitHub Actions on a version tag)
- Recorded from: `bbc436b`, `e03f012`, `fd55733`, `1f57873`, `576b79c`, `9aceb76`
  (2026-11-15 to 2026-11-18), `scripts/release-android.sh`, `AGENTS.md`

## Context

The Tauri app released through GitLab CI and semantic-release. CI jobs for the Rust core and
Android verify were added on 2026-11-15 (`bbc436b`) and removed two days later with the Tauri app
and its GitLab CI (`e03f012`). Reason for dropping CI: not recorded.

## Decision

- `scripts/release-android.sh VERSION` runs `scripts/check.sh` first unless `--skip-checks` is
  given (`eed548a`), then builds the signed arm64 release APK into `dist/`, refuses
  the debug key and any certificate other than the release key (`CN=akon-money`, SHA-256 prefix
  `63ffb080…`), and creates the annotated tag `vVERSION` on HEAD (refusing a dirty tree or an
  existing tag; `--no-tag` for a dry build).
- versionCode = major·10⁶ + minor·10³ + patch; versions continue the old app's 0.3.x line; 0.4.1 is
  the first Kotlin release (`AGENTS.md`).
- A `preview` build type gives release optimizations with the `.next` application ID suffix and
  the debug key, so it installs next to the release app (`1f57873`).
- The owner pushes commits and tags; agents never push.

## Consequences

- There is no CI. The only pre-release gate is `scripts/check.sh`, run by the release script.
- A release installs over the previous one only with the same key and a higher versionCode;
  Android blocks downgrades (`docs/rollback.md`).
- `apps/android/keystore.properties` and `*.keystore` are never committed.
