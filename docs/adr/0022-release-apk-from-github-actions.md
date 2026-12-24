# 0022. Build the signed release APK in GitHub Actions on a version tag

- Status: accepted
- Supersedes in part: [0006](0006-local-only-releases.md) (where the release APK is built)
- Amended by: [0028](0028-release-reuses-ci.md) (the build skips `scripts/check.sh` when CI on `main` already
  passed on the same commit)
- Recorded from: the owner's request (2026-12-23), the owner's decisions to sign in a separate step and then a separate job, `.github/workflows/release.yml` and `scripts/sign-apk.sh`

## Context

Releases were built only on the owner's machine with `scripts/release-android.sh` (ADR 0006). The
owner asked for the APK to be built by GitHub when a version tag is pushed, ahead of making the
repository public.

## Decision

- `.github/workflows/release.yml` runs on a pushed tag matching `vMAJOR.MINOR.PATCH`.
- It runs two jobs on separate runners, `build` and `sign`.
- `build` has no environment and only `contents: read` (plus `actions: read` since ADR 0028), so no
  secret exists in it. It runs the same script as a local release, inside the flake's `release`
  devshell (the Android SDK and NDK without the emulator and system images):
  `nix develop .#release --command scripts/release-android.sh VERSION --no-tag --unsigned`. So
  `scripts/check.sh` runs first (ADR 0028: unless CI on `main` already passed on the commit), and
  Gradle builds `app-release-unsigned.apk` because the script points `akon.keystoreProperties` at a
  path that cannot exist. It uploads only
  `dist/akon-money-VERSION-android-arm64-unsigned.apk` as the artifact `unsigned-apk`, kept for
  1 day; the unsigned APK is not secret.
- `sign` (`needs: build`) runs in the GitHub environment `release` with `contents: write`, and runs
  no build code: no Gradle, no cargo, no `scripts/check.sh`. It checks out the repository (for
  `scripts/sign-apk.sh` and the flake), downloads the artifact into `dist/`, builds the flake's
  `sign` devshell (`nix develop .#sign --command true`) while no key exists, writes the key from the
  environment's secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD` and
  `ANDROID_KEY_PASSWORD`, plus the environment variable `ANDROID_KEY_ALIAS` (not a secret: as a
  secret, its short value `akon` was masked everywhere it appears in the logs), to the gitignored `apps/android/release.keystore` and
  `apps/android/keystore.properties`, runs `scripts/sign-apk.sh` in the flake's `sign` devshell
  (build-tools 37.0.0 and a JDK only), removes both files in a step that always runs, and publishes
  the release with the annotated tag's message, read through the GitHub API (`gh release create
  --notes-from-tag` needs a local tag object, which the checkout doesn't fetch).
  The key never exists on a runner where Gradle plugins, Rust build scripts or their dependencies
  ran, so nothing they left running can read it.
- `scripts/sign-apk.sh` is the only place a release is signed and verified, locally and in CI:
  zipalign with 16 KB pages, then Google's `apksigner` with the passwords passed only through
  environment variables; it refuses the debug key and any certificate other than the release key.
- The APK is signed with apksigner's defaults for minSdk 26 (v2 and v3 schemes). Android matches
  updates by certificate, so it installs over earlier releases Gradle signed with the same key.
- The sign job publishes a GitHub release for the tag with the signed APK and its `.sha256`, titled
  `akon-money VERSION`, with the annotated tag's message as the notes.
- Third-party actions are pinned to a full commit SHA (`actions/checkout` v7.0.1,
  `cachix/install-nix-action` v32.1.1, `actions/upload-artifact` v7.0.2,
  `actions/download-artifact` v8.0.2). The workflow token is read-only except `contents: write`
  for the sign job.

## Consequences

- A release is: commit on `main`, then `git tag -a vX.Y.Z -m "…"` and `git push origin vX.Y.Z`
  (ADR 0028: after `main`'s CI passed, to skip a second `scripts/check.sh`).
  The local script still works for an offline or dry build.
- The unsigned APK passes between the jobs as an artifact; anyone who can read the workflow run can
  download it for 1 day. It holds nothing secret, and the signed APK is published anyway.
- Anyone who can push a `v*` tag can start a build. The `release` environment limits its secrets
  to `v*` tags and requires the owner's approval before the sign job runs; that approval is the
  main control against a malicious tag or a tampered APK, since the split protects the key, not
  what gets signed. The `v*` tag ruleset that limits who can create such tags must be enabled.
- Accepted residual risk: zipalign and aapt2 (native code) parse the untrusted unsigned APK on the sign runner while the key is on disk, as apksigner must anyway.
- Each run downloaded the Nix toolchain and Gradle dependencies with no cache; ADR 0023 adds caches
  that `main` writes and the build job only restores.
- A public repository shows the workflow and its logs, never the secret values.
