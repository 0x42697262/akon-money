# 0023. Check every push to main and every pull request, and warm the release caches from main

- Status: accepted
- Builds on: [0022](0022-release-apk-from-github-actions.md) (the release workflow)
- Recorded from: the owner's request (2026-12-24) after the first green release (v0.4.3) took about
  28 minutes with no cache, `.github/workflows/ci.yml`, `.github/workflows/release.yml` and
  `scripts/tests/ci-workflow.sh`

## Context

`scripts/check.sh` ran only on the owner's machine and in the release `build` job. Every release
downloaded the whole Nix toolchain (the Android SDK and NDK, the Rust toolchain, a JDK), every Gradle
dependency and every crate. GitHub keeps caches per ref: a run can restore caches written on its own
ref and on the default branch (`main`), but a tag run cannot restore a cache written by another tag.
So only runs on `main` can write caches a release reads.

## Decision

- `.github/workflows/ci.yml` runs on `push` to `main` and on `pull_request`, never on
  `pull_request_target` (which runs with the base branch's cache scope and token for code from a
  fork). The token is `contents: read`, there is no environment and no secret. Runs share a
  concurrency group per ref; a newer push to a pull request cancels the older run. A running `main`
  run is never cancelled; a queued one can be replaced by a newer push.
- One job: free disk, checkout (`persist-credentials: false`), install Nix, restore the three caches,
  `nix develop .#release --profile "$RUNNER_TEMP/release-shell" --command scripts/check.sh`, then
  save the caches. The `release` devshell is the one the release build uses, so the caches hold
  exactly what a release needs. `--profile` makes the shell a GC root, so the garbage collection
  before the save keeps it.
- Every save step has `if: github.event_name == 'push' && github.ref == 'refs/heads/main' && …`.
  Pull request runs only restore. A pull request's cache would sit in `refs/pull/N/merge`, where no
  release can read it anyway; not saving keeps the 10 GB budget for the caches that matter and
  leaves `main` as the only writer of anything a release restores.
- The caches (same `path` and key text in both workflows, which `scripts/tests/ci-workflow.sh`
  checks, because a cache's version depends on its paths):

  | Cache | Action | Paths | Key | Fallback prefix |
  |---|---|---|---|---|
  | Nix store | `nix-community/cache-nix-action/restore` and `/save` v7.0.2 | `/nix` (the action's default) | `nix-release-Linux-` + `hashFiles('flake.nix', 'flake.lock')` | `nix-release-Linux-` |
  | Gradle | `actions/cache/restore` and `/save` v6.1.0 | `~/.gradle/caches`, `~/.gradle/wrapper` | `gradle-Linux-` + hash of `apps/android/**/*.gradle.kts`, `libs.versions.toml`, `gradle-wrapper.properties`, `verification-metadata.xml` | `gradle-Linux-` |
  | Cargo | `actions/cache/restore` and `/save` v6.1.0 | `~/.cargo/registry/index`, `~/.cargo/registry/cache`, `~/.cargo/git/db` | `cargo-Linux-` + `hashFiles('Cargo.lock')` | `cargo-Linux-` |

  A save runs only when the restore missed the exact key, so a cache is written once per key and
  never rewritten.
- The Nix save collects all garbage first (`gc-max-store-size-linux: 0`): after a fallback restore
  the old toolchain is unreferenced and is dropped, so the cache stays the size of the release
  shell's closure plus Nix itself. Flake input sources are not GC roots and are fetched again each
  run (small).
- Cargo caches only the downloaded crates and the index, not `registry/src` (cargo unpacks it again
  from `registry/cache`) and not `target/`: `target/` is several GB after clippy, the tests and the
  Android builds, changes on every commit, and would take a large share of the budget for little
  gain.
- The release `build` job restores the same three caches with the restore-only actions and never
  saves. The `sign` job has no cache step at all: the key only ever shares a runner with the sign
  shell (`build-tools` 37.0.0 and a JDK) that the job builds itself, never with restored cache
  content.
- `scripts/tests/ci-workflow.sh` and `scripts/tests/release-workflow.sh` check all of this with
  plain text tools: no secrets, environment or `pull_request_target` in `ci.yml`, a read-only token,
  every save gated on a push to `main` (each save's `if:` must be exactly
  `github.event_name == 'push' && github.ref == 'refs/heads/main' && steps.<id>.outputs.<hit> != 'true'`,
  so a negation, `always()`, `||` or a quoted string fails), the release build restoring the
  same caches and never saving, no cache in the sign job, and every action pinned to a commit SHA.

## Size budget

GitHub keeps 10 GB of caches per repository and evicts the least recently used. Measured on the dev
machine, compressed with zstd like the cache actions:

| Cache | On disk | Compressed |
|---|---|---|
| Nix store (`nix path-info -rS` of the `release` shell: 209 paths, the NDK alone 1.9 GiB) | 7.0 GiB | about 2.4 GB |
| Gradle (`GRADLE_USER_HOME` after `./gradlew verify` from empty: `modules-2` 691 MB, `9.9.0` transforms 742 MB, `build-cache-1` 210 MB, wrapper 147 MB) | 1.8 GB | about 0.9 GB |
| Cargo (index and crate archives after `cargo fetch` from empty) | 29 MB | about 20 MB |
| Total for one set of keys | | about 3.4 GB |

When a key changes, the old cache stays until it is evicted (unused for 7 days or pushed out by
newer ones), so two sets of keys (about 7 GB) can exist at once, still under the 10 GB limit and the
8 GB target. Nothing else in the repository writes caches.

## Consequences

- A release on a commit whose `main` CI run finished restores everything and only builds. The first
  `main` run after a `flake.lock`, Gradle or `Cargo.lock` change restores the previous cache through
  the prefix and writes a new one.
- A tag pushed before `main`'s CI run has saved the caches builds cold, as before.
- Restored dependency artifacts in Gradle's `modules-2` still pass `verification-metadata.xml`, but
  Gradle build-cache outputs (`build-cache-1`), transforms (`9.9.0`), the unpacked wrapper
  distribution (its `distributionSha256Sum` is checked only on download) and the restored Nix store
  (the action merges the store database; Nix checks no hash or signature) are used as they are.
  Only `main` runs write the caches, so no new writer is trusted. The caches do add persistence:
  something that ran during `scripts/check.sh` on `main` (a compromised Gradle plugin or crate build
  script) could tamper with `/nix` or `~/.gradle` before the save, and the prefix fallback carries
  that into later keys and every later release `build` job (never `sign`).
- Recovery: after a suspected dependency compromise, run `gh cache delete --all` before the next
  tag, so the next `main` run rebuilds every cache from scratch.
- The Gradle cache restored through the prefix carries old dependencies forward until Gradle's own
  cleanup drops the ones unused for 30 days; a fresh `gradle-wrapper.properties` or `libs.versions.toml` key does not start
  from empty.
- The owner must add the four new action entries to the repository's Actions settings (see
  `AGENTS.md`).
