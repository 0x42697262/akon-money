# 0022. Build the signed release APK in GitHub Actions on a version tag

- Status: accepted
- Supersedes in part: [0006](0006-local-only-releases.md) (where the release APK is built)
- Recorded from: the owner's request (2026-12-23), the owner's decision to sign in a separate step, `.github/workflows/release.yml` and `scripts/sign-apk.sh`

## Context

Releases were built only on the owner's machine with `scripts/release-android.sh` (ADR 0006). The
owner asked for the APK to be built by GitHub when a version tag is pushed, ahead of making the
repository public.

## Decision

- `.github/workflows/release.yml` runs on a pushed tag matching `vMAJOR.MINOR.PATCH`.
- It runs in the GitHub environment `release`; the signing key comes from that environment's
  secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and
  `ANDROID_KEY_PASSWORD`.
- The build uses the same script as a local release, inside the flake's `release` devshell (the
  Android SDK and NDK without the emulator and system images), with no key on disk:
  `nix develop .#release --command scripts/release-android.sh VERSION --no-tag --unsigned`. So
  `scripts/check.sh` runs first, and Gradle builds `app-release-unsigned.apk` because the script
  points `akon.keystoreProperties` at a path that cannot exist.
- The key exists only while it signs: the job then writes it to the gitignored
  `apps/android/release.keystore` and `apps/android/keystore.properties`, runs
  `scripts/sign-apk.sh` (zipalign with 16 KB pages, then Google's `apksigner` with the passwords
  passed only through environment variables), and removes both files in a step that always runs.
  `scripts/sign-apk.sh` is the only place a release is signed and verified, locally and in CI: it
  refuses the debug key and any certificate other than the release key. In CI, Gradle plugins, Rust
  build scripts and their dependencies never run while the key is on disk.
- The APK is signed with apksigner's defaults for minSdk 26 (v2 and v3 schemes). Android matches
  updates by certificate, so it installs over earlier releases Gradle signed with the same key.
- The unsigned APK is deleted before publishing.
- The job publishes a GitHub release for the tag with the APK and its `.sha256`, titled
  `akon-money VERSION`, with the annotated tag's message as the notes.
- Third-party actions are pinned to a full commit SHA (`actions/checkout` v7.0.1,
  `cachix/install-nix-action` v32.1.1). The workflow token is read-only except `contents: write`
  for the release job.

## Consequences

- A release is: commit on `main`, then `git tag -a vX.Y.Z -m "…"` and `git push origin vX.Y.Z`.
  The local script still works for an offline or dry build.
- The signing step runs on the same runner as the build, so a process the build left running could
  still see the key while it is written; a separate signing job on a fresh runner would close that.
- Anyone who can push a `v*` tag can start a signed build. The `release` environment limits its
  secrets to `v*` tags, and a tag ruleset limits who can create them.
- Each run downloads the Nix toolchain and Gradle dependencies; there is no cache yet.
- A public repository shows the workflow and its logs, never the secret values.
