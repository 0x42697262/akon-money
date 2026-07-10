{
  description = "akon-money — offline-first, multi-currency, tamper-evident expense tracker";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
    rust-overlay = {
      url = "github:oxalica/rust-overlay";
      inputs.nixpkgs.follows = "nixpkgs";
    };
    flake-utils.url = "github:numtide/flake-utils";
  };

  outputs = { self, nixpkgs, rust-overlay, flake-utils }:
    flake-utils.lib.eachDefaultSystem (system:
      let
        overlays = [ (import rust-overlay) ];
        pkgs = import nixpkgs {
          inherit system overlays;
          config = {
            # Android SDK/NDK and some Java bits are unfree; the SDK also needs
            # its licenses accepted non-interactively for a reproducible build.
            allowUnfree = true;
            android_sdk.accept_license = true;
          };
        };

        # ── Rust toolchain (host + Android cross targets) ──────────────────────
        # rust-src is needed by some tooling / -Z build-std scenarios; clippy and
        # rustfmt are pulled in so CI and local dev use the same pinned versions.
        rustToolchain = pkgs.rust-bin.stable.latest.default.override {
          extensions = [ "rust-src" "clippy" "rustfmt" ];
          targets = [
            "aarch64-linux-android"    # 64-bit ARM phones (the primary device target)
            "armv7-linux-androideabi"  # 32-bit ARM
            "i686-linux-android"       # 32-bit x86 emulator
            "x86_64-linux-android"     # 64-bit x86 emulator
          ];
        };

        # ── Android SDK / NDK ──────────────────────────────────────────────────
        # NOTE: the exact version strings below must exist in the pinned nixpkgs,
        # or `nix develop` fails at eval with "version X not available". If that
        # happens, either bump the string or drop the line to accept androidenv's
        # default. cmdline-tools & platform-tools are intentionally left at their
        # defaults (they track the nixpkgs pin and rarely need pinning).
        ndkVersion = "27.0.12077973";
        # Emulator system image. x86_64 + API 34 runs KVM-accelerated on an
        # x86_64 host — the fast path.
        #
        # ⚠ This needs /dev/kvm. Inside an Incus/LXC container it isn't present
        #   by default and the x86_64 emulator refuses to boot. Two options:
        #     1. Expose KVM from the host (fast path, keeps this config):
        #          incus config device add <container> kvm unix-char source=/dev/kvm
        #     2. KVM-free fallback — set systemImageAbi = "arm64-v8a" below; the
        #        emulator then runs it under QEMU software translation (TCG). No
        #        /dev/kvm needed, but boot is slow. (emu-start already uses
        #        software GL, so no GPU passthrough is required either way.)
        #   Or skip the emulator entirely and develop against the desktop target
        #   (`pnpm tauri dev`, webkitgtk) — no KVM involved.
        avdApi = "34";
        systemImageType = "google_apis";
        systemImageAbi = "x86_64";
        androidComposition = pkgs.androidenv.composeAndroidPackages {
          # 34 → the emulator system image (avdApi below); 36 → compileSdk/targetSdk
          # that Tauri's generated gen/android project uses. BOTH platform SDKs must
          # exist in the read-only store, else the Android Gradle Plugin tries to
          # auto-install them and dies with "SDK directory is not writable".
          platformVersions = [ "34" "36" ];
          buildToolsVersions = [ "35.0.0" ];  # AGP 8.11's default build-tools version
          includeNDK = true;
          ndkVersions = [ ndkVersion ];
          # Local emulator instead of a physical device.
          includeEmulator = true;
          includeSystemImages = true;
          systemImageTypes = [ systemImageType ];
          abiVersions = [ systemImageAbi ];
        };
        androidSdk = androidComposition.androidsdk;
        androidSdkRoot = "${androidSdk}/libexec/android-sdk";

        # ── Project-local Postgres helpers ─────────────────────────────────────
        # A throwaway cluster under ./.pg on a non-default port, so it never
        # collides with a system Postgres. Data + socket are inside the repo.
        pgPort = "5433";
        pgDb = "akon_money";

        pg-start = pkgs.writeShellScriptBin "pg-start" ''
          set -euo pipefail
          : "''${PGDATA:?run inside the nix devshell}"
          mkdir -p "$PGHOST"
          if [ ! -s "$PGDATA/PG_VERSION" ]; then
            echo "initdb: creating cluster in $PGDATA"
            initdb --auth=trust --username=postgres --encoding=UTF8 --no-locale "$PGDATA" >/dev/null
          fi
          if ${pkgs.postgresql_16}/bin/pg_ctl status -D "$PGDATA" >/dev/null 2>&1; then
            echo "postgres already running"
          else
            pg_ctl start -D "$PGDATA" -l "$PGDATA/server.log" \
              -o "-p ${pgPort} -k $PGHOST -c listen_addresses=127.0.0.1"
          fi
          createdb -h "$PGHOST" -p ${pgPort} -U postgres ${pgDb} 2>/dev/null || true
          echo "postgres up · 127.0.0.1:${pgPort} · socket $PGHOST · db ${pgDb}"
        '';

        pg-stop = pkgs.writeShellScriptBin "pg-stop" ''
          set -euo pipefail
          : "''${PGDATA:?run inside the nix devshell}"
          pg_ctl stop -D "$PGDATA" -m fast || true
        '';

        pg-reset = pkgs.writeShellScriptBin "pg-reset" ''
          set -euo pipefail
          : "''${PGDATA:?run inside the nix devshell}"
          pg_ctl stop -D "$PGDATA" -m immediate 2>/dev/null || true
          rm -rf "$PGDATA"
          echo "wiped $PGDATA — run pg-start to reinitialize"
        '';

        # ── Android emulator helpers ───────────────────────────────────────────
        # AVDs live in ~/.android/avd (writable home, not the read-only store).
        avdName = "akon";
        avd-create = pkgs.writeShellScriptBin "avd-create" ''
          set -euo pipefail
          : "''${ANDROID_HOME:?run inside the nix devshell}"
          name="''${1:-${avdName}}"
          pkg="system-images;android-${avdApi};${systemImageType};${systemImageAbi}"
          if avdmanager list avd 2>/dev/null | grep -q "Name: $name"; then
            echo "avd '$name' already exists"
          else
            echo "no" | avdmanager create avd --name "$name" --package "$pkg"
            echo "created avd '$name' ($pkg)"
          fi
        '';
        emu-start = pkgs.writeShellScriptBin "emu-start" ''
          set -euo pipefail
          : "''${ANDROID_HOME:?run inside the nix devshell}"
          name="''${1:-${avdName}}"; shift || true
          # Refuse to start a second instance of the same AVD (that aborts with a
          # confusing FATAL). Reuse the running one instead.
          if adb devices 2>/dev/null | grep -q '^emulator-'; then
            echo "an emulator is already running — reuse it (emu-view / tauri android dev):"
            adb devices | grep '^emulator-'
            echo "to restart it: adb -s <id> emu kill"
            exit 0
          fi
          # Headless boot. The bundled emulator Qt has no wayland plugin, and the
          # shared X :0 needs auth we don't have — so skip the host window entirely
          # (-no-window) and view the screen with scrcpy (`emu-view`), which speaks
          # wayland. swiftshader = software GL, so no GPU passthrough is needed.
          echo "booting '$name' headless — run 'emu-view' once it's up to see the screen"
          exec emulator -avd "$name" -no-window -gpu swiftshader_indirect "$@"
        '';
        emu-view = pkgs.writeShellScriptBin "emu-view" ''
          set -euo pipefail
          # Mirror + control the running device over adb.
          # No GPU here, and scrcpy's SDL can't do a *software* framebuffer on
          # wayland ("Window framebuffer support not available"). X11's software
          # framebuffer works, so render over the shared X :0 instead.
          # One-time host grant required (host owns :0):  xhost +local:
          export SDL_VIDEODRIVER=x11
          exec scrcpy --render-driver=software "$@"
        '';

        # ── Android release signing ────────────────────────────────────────────
        # keytool (from the JDK) generates the keystore at RUNTIME into a
        # gitignored file. We deliberately do NOT produce it as a nix build output
        # -- a private signing key must never land in the world-readable store.
        # Generates once and refuses to clobber: regenerating changes the app
        # signature and breaks updates for anyone who installed the old build.
        android-keygen = pkgs.writeShellScriptBin "android-keygen" ''
          set -euo pipefail
          ks="src-tauri/gen/android/release.keystore"
          props="src-tauri/gen/android/keystore.properties"
          alias="''${1:-akon}"
          if [ -f "$ks" ]; then
            echo "keystore already exists at $ks — refusing to overwrite"
            exit 0
          fi
          read -rsp "keystore password: " pw; echo
          ${pkgs.jdk17}/bin/keytool -genkeypair -v \
            -keystore "$ks" -storepass "$pw" -keypass "$pw" \
            -alias "$alias" -keyalg RSA -keysize 2048 -validity 10000 \
            -dname "CN=akon-money"
          umask 077
          {
            echo "storeFile=release.keystore"
            echo "storePassword=$pw"
            echo "keyAlias=$alias"
            echo "keyPassword=$pw"
          } > "$props"
          chmod 600 "$ks" "$props"
          echo "wrote $ks and $props (both gitignored)"
        '';

        # ── One-command local release ──────────────────────────────────────────
        # Runs the same steps CI would: build the signed arm64 APK and cut a
        # release via semantic-release (--no-ci lets it run outside a pipeline).
        # Needs GITLAB_TOKEN in the env and a keystore from `android-keygen`.
        # Pass --dry-run to preview the next version without pushing anything.
        release = pkgs.writeShellScriptBin "release" ''
          set -euo pipefail
          : "''${GITLAB_TOKEN:?set GITLAB_TOKEN (a project access token with api + write_repository)}"
          export GITLAB_URL="''${GITLAB_URL:-https://seggs.wineff.net}"
          pnpm install --frozen-lockfile
          pnpm dlx \
            --package semantic-release \
            --package @semantic-release/exec \
            --package @semantic-release/git \
            --package @semantic-release/gitlab \
            semantic-release --no-ci "$@"
        '';
      in
      {
        devShells.default = pkgs.mkShell {
          # pkg-config must be a native input so the desktop Tauri build can
          # discover webkitgtk/gtk/soup via PKG_CONFIG_PATH.
          nativeBuildInputs = [ pkgs.pkg-config ];

          # Runtime libs for `tauri dev` on the Linux desktop (the webview host).
          buildInputs = [
            pkgs.webkitgtk_4_1
            pkgs.gtk3
            pkgs.libsoup_3
            pkgs.glib
            pkgs.openssl
            pkgs.librsvg
          ];

          packages = [
            rustToolchain
            androidSdk

            pkgs.nodejs_22
            pkgs.pnpm
            pkgs.jdk17

            pkgs.postgresql_16
            pkgs.sqlx-cli
            pkgs.cargo-nextest

            pg-start
            pg-stop
            pg-reset

            avd-create
            emu-start
            emu-view
            pkgs.scrcpy

            android-keygen
            release
          ];

          shellHook = ''
            # ── Android toolchain (Tauri reads these) ──
            export ANDROID_HOME="${androidSdkRoot}"
            export ANDROID_SDK_ROOT="${androidSdkRoot}"
            export NDK_HOME="${androidSdkRoot}/ndk/${ndkVersion}"
            export JAVA_HOME="${pkgs.jdk17.home}"
            # Force Gradle to use the Nix-provided aapt2 instead of downloading an
            # incompatible prebuilt (a common Nix + Android Gradle failure).
            export GRADLE_OPTS="-Dorg.gradle.project.android.aapt2FromMavenOverride=${androidSdkRoot}/build-tools/35.0.0/aapt2"
            # Put adb / emulator / avdmanager on PATH (they live under the SDK dir).
            export PATH="${androidSdkRoot}/platform-tools:${androidSdkRoot}/emulator:${androidSdkRoot}/cmdline-tools/latest/bin:$PATH"

            # ── Project-local Postgres ──
            export PGDATA="$PWD/.pg/data"
            export PGHOST="$PWD/.pg/socket"
            export PGPORT="${pgPort}"
            export DATABASE_URL="postgres://postgres@127.0.0.1:${pgPort}/${pgDb}"

            echo "akon-money devshell ready"
            echo "  rust    $(rustc --version 2>/dev/null | cut -d' ' -f2)   node $(node --version)"
            echo "  postgres: pg-start / pg-stop / pg-reset   DATABASE_URL set"
            echo "  android : ANDROID_HOME + NDK_HOME set"
            echo "  emulator: avd-create · emu-start (headless) · emu-view (scrcpy window)"
            echo "  release : android-keygen (once) · release (build signed APK + cut release)"
            if [ ! -w /dev/kvm ]; then
              echo "  ⚠ /dev/kvm not writable — emulator will be slow or fail."
              echo "    add yourself to the 'kvm' group (or fix its perms) and re-log."
            fi
          '';
        };

        # Lean shell for CI test/lint jobs: Rust (cargo tests) + node/pnpm
        # (frontend). No Android SDK, emulator, JDK or Postgres -- the Android
        # release job uses the full default shell, which already sets up the
        # SDK/NDK/JDK env in its shellHook.
        devShells.ci = pkgs.mkShell {
          packages = [
            rustToolchain
            pkgs.nodejs_22
            pkgs.pnpm
          ];
        };
      });
}
