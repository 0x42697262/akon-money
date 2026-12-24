# 0027. Robolectric reads the android-all jar that Gradle resolved and verified, never the network

- Status: accepted
- Builds on: [0023](0023-ci-and-caches.md) (the CI check and its Gradle cache)
- Recorded from: CI run 51504226248 on `main` (Robolectric tests failed with an `IOException` while
  downloading), `apps/android/build.gradle.kts` and the Robolectric 4.17 sources
  (`DefaultSdkProvider`, `LegacyDependencyResolver`, `LocalDependencyResolver`)

## Context

Every Robolectric test runs on an `android-all-instrumented` jar for its SDK level. Robolectric 4.17
fetched that jar itself at test time from Maven Central (`MavenDependencyResolver`, cached in
`~/.m2/repository`), outside Gradle. So the jar (about 200 MB) was not checked against
`verification-metadata.xml`, it was not in the Gradle cache that CI restores, and a network blip
failed `./gradlew verify` in CI run 51504226248 (`classMethod FAILED … ExecutionException …
IOException`); the next runs passed.

## Decision

- Every Robolectric test pins `@Config(sdk = [35])`, so the tests need one jar.
  `DefaultSdkProvider` in 4.17 maps API 35 to `org.robolectric:android-all-instrumented` version
  `15-robolectric-13954326-i7` (Android version `15`, build `13954326`, preinstrumented version
  `i7`). `libs.versions.toml` holds it as `robolectric-android-all` next to `robolectric`.
- The root `apps/android/build.gradle.kts` resolves it in the non-transitive configuration
  `robolectricAndroidAll`, so Gradle downloads it, checks its sha256 in `verification-metadata.xml`
  and caches it like every other dependency. The `syncRobolectricAndroidAll` task copies it into
  `apps/android/build/robolectric-android-all/` once for the whole build.
- The same file gives every `Test` task in a module with the Android application or library plugin
  the JVM arguments `-Drobolectric.offline=true` and
  `-Drobolectric.dependency.dir=<that directory>` (a `CommandLineArgumentProvider` whose jar input
  makes the test tasks depend on the copy). `LegacyDependencyResolver` then uses a
  `LocalDependencyResolver`, which looks only for `<artifactId>-<version>.jar` in that directory and
  never opens a connection. The directory alone selects that resolver; `robolectric.offline` is a
  second guard (without the directory it fails loudly instead of downloading).
- A test with a new SDK level fails loudly until its jar is added: `Path is not a file:
  …/android-all-instrumented-….jar` for SDKs up to 35, or, for SDK 36 and later, a sandbox error
  that the level needs Java 21 (the devshell has 17) before the jar is even looked up. Its jar is
  added to the configuration (version from `DefaultSdkProvider` of the Robolectric in use) and
  `verification-metadata.xml` is regenerated. A Robolectric upgrade must update
  `robolectric-android-all` the same way when the preinstrumented version or the build changes.

## Consequences

- `./gradlew verify` needs the network only while Gradle resolves dependencies; the tests run with no
  network (checked under `unshare -rn` with `--offline`; on the old setup the same run fails with
  `SocketException` in `MavenArtifactFetcher`).
- The jar is verified by sha256 and travels in the restored Gradle cache (`modules-2`), so CI no
  longer downloads it on each cold runner, and a tampered or truncated download fails resolution
  instead of a test.
- The copy costs about 200 MB in `apps/android/build/`, once, instead of one copy per module.
