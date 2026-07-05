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
        androidComposition = pkgs.androidenv.composeAndroidPackages {
          platformVersions = [ "34" ];      # Tauri 2 targets API 34; min SDK is 24
          buildToolsVersions = [ "34.0.0" ];
          includeNDK = true;
          ndkVersions = [ ndkVersion ];
          includeEmulator = false;
          includeSystemImages = false;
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
          ];

          shellHook = ''
            # ── Android toolchain (Tauri reads these) ──
            export ANDROID_HOME="${androidSdkRoot}"
            export ANDROID_SDK_ROOT="${androidSdkRoot}"
            export NDK_HOME="${androidSdkRoot}/ndk/${ndkVersion}"
            export JAVA_HOME="${pkgs.jdk17.home}"
            # Force Gradle to use the Nix-provided aapt2 instead of downloading an
            # incompatible prebuilt (a common Nix + Android Gradle failure).
            export GRADLE_OPTS="-Dorg.gradle.project.android.aapt2FromMavenOverride=${androidSdkRoot}/build-tools/34.0.0/aapt2"

            # ── Project-local Postgres ──
            export PGDATA="$PWD/.pg/data"
            export PGHOST="$PWD/.pg/socket"
            export PGPORT="${pgPort}"
            export DATABASE_URL="postgres://postgres@127.0.0.1:${pgPort}/${pgDb}"

            echo "akon-money devshell ready"
            echo "  rust    $(rustc --version 2>/dev/null | cut -d' ' -f2)   node $(node --version)"
            echo "  postgres: pg-start / pg-stop / pg-reset   DATABASE_URL set"
            echo "  android : ANDROID_HOME + NDK_HOME set"
          '';
        };
      });
}
