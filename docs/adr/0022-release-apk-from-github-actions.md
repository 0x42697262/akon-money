# 0022. Build the signed release APK in GitHub Actions on a version tag

- Status: accepted
- Supersedes in part: [0006](0006-local-only-releases.md) (where the release APK is built)
- Recorded from: the owner's request (2026-12-23) and `.github/workflows/release.yml`

## Context

Releases were built only on the owner's machine with `scripts/release-android.sh` (ADR 0006). The
owner asked for the APK to be built by GitHub when a version tag is pushed, ahead of making the
repository public.

## Decision

- `.github/workflows/release.yml` runs on a pushed tag matching `vMAJOR.MINOR.PATCH`.
- It runs in the GitHub environment `release`; the signing key comes from that environment's
  secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and
  `ANDROID_KEY_PASSWORD`, written to the gitignored `apps/android/release.keystore` and
  `apps/android/keystore.properties` for the build and removed afterwards.
- The build uses the same script as a local release, inside the flake's `release` devshell (the
  Android SDK and NDK without the emulator and system images):
  `nix develop .#release --command scripts/release-android.sh VERSION --no-tag`. So `scripts/check.sh`
  runs first, and the script refuses the debug key and any certificate other than the release key.
- The job publishes a GitHub release for the tag with the APK and its `.sha256`, titled
  `akon-money VERSION`, with the annotated tag's message as the notes.
- Third-party actions are pinned to a full commit SHA (`actions/checkout` v7.0.1,
  `cachix/install-nix-action` v32.1.1). The workflow token is read-only except `contents: write`
  for the release job.

## Consequences

- A release is: commit on `main`, then `git tag -a vX.Y.Z -m "…"` and `git push origin vX.Y.Z`.
  The local script still works for an offline or dry build.
- Anyone who can push a `v*` tag can start a signed build. The `release` environment limits its
  secrets to `v*` tags, and a tag ruleset limits who can create them.
- Each run downloads the Nix toolchain and Gradle dependencies; there is no cache yet.
- A public repository shows the workflow and its logs, never the secret values.
