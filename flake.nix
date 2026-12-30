{
  description = "Akon Money — offline-first, multi-currency, tamper-evident expense tracker";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
    rust-overlay = {
      url = "github:oxalica/rust-overlay";
      inputs.nixpkgs.follows = "nixpkgs";
    };
    flake-utils.url = "github:numtide/flake-utils";
  };

  outputs = { self, nixpkgs, rust-overlay, flake-utils }:
    {
      # The self-hosted sync server's NixOS module (ADR 0031, server/selfhost/README.md):
      # `services.akon-sync`, with the package below as its default.
      nixosModules.akon-sync = import ./server/selfhost/module.nix self;
      nixosModules.default = self.nixosModules.akon-sync;
    }
    // flake-utils.lib.eachDefaultSystem (system:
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
            "wasm32-unknown-unknown"   # the Cloudflare Worker (workers-rs)
          ];
        };

        # ── Cloudflare Worker tools (workers-rs 0.8.7) ─────────────────────────
        # Built here because the nixpkgs pin lacks the exact versions workers-rs
        # 0.8.7 needs: worker-build 0.8.7, and a wasm-bindgen CLI that must equal
        # the wasm-bindgen crate version (0.2.130) exactly. The shellHook points
        # worker-build at these, wasm-opt and esbuild so it downloads nothing.
        wasmBindgenCli = pkgs.buildWasmBindgenCli rec {
          src = pkgs.fetchCrate {
            pname = "wasm-bindgen-cli";
            version = "0.2.130";
            hash = "sha256-9Og1O/6/VC3sc5hBjoIWBErmLW2UHGMsTQO+6+m/dng=";
          };
          cargoDeps = pkgs.rustPlatform.fetchCargoVendor {
            inherit src;
            inherit (src) pname version;
            hash = "sha256-j81sUf1m5yXU4FJfGj7GV+hdqVCV8mRmNb0QIsMCjqw=";
          };
        };
        workerBuild = pkgs.rustPlatform.buildRustPackage rec {
          pname = "worker-build";
          version = "0.8.7";
          src = pkgs.fetchCrate {
            inherit pname version;
            hash = "sha256-xeIjka/SfDC8KVkzQRTqt/HT6B4heAYH94jCZ4aEdeQ=";
          };
          cargoHash = "sha256-o0WqkB2ey36wH26RSnCLWCX4uToKYGme+Y69JdOttrM=";
          buildInputs = [ pkgs.openssl ];
          nativeBuildInputs = [ pkgs.pkg-config ];
          meta.mainProgram = "worker-build";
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
        avdApi = "34";
        systemImageType = "google_apis";
        systemImageAbi = "x86_64";
        androidComposition = pkgs.androidenv.composeAndroidPackages {
          # 34 → the emulator system image (avdApi below); 36 → targetSdk and
          # 37 → compileSdk of the Kotlin app (apps/android, AGP 9.5). Platform SDKs
          # must exist in the read-only store, else the Android Gradle Plugin tries to
          # auto-install them and dies with "SDK directory is not writable".
          platformVersions = [ "34" "36" "37" ];
          buildToolsVersions = [ "35.0.0" "36.0.0" "37.0.0" ];  # 36/37: AGP 9.5; 35: left from the removed web app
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

        releaseComposition = pkgs.androidenv.composeAndroidPackages {
          platformVersions = [ "36" "37" ];
          buildToolsVersions = [ "36.0.0" "37.0.0" ];
          includeNDK = true;
          ndkVersions = [ ndkVersion ];
        };
        releaseSdk = releaseComposition.androidsdk;
        releaseSdkRoot = "${releaseSdk}/libexec/android-sdk";

        signComposition = pkgs.androidenv.composeAndroidPackages {
          platformVersions = [ ];
          buildToolsVersions = [ "37.0.0" ];
          toolsVersion = null;
          includeNDK = false;
          includeCmake = false;
          includeEmulator = false;
          includeSystemImages = false;
        };
        signSdk = signComposition.androidsdk;
        signSdkRoot = "${signSdk}/libexec/android-sdk";

        androidEnv = sdkRoot: ''
          # ── Android toolchain environment ──
          export ANDROID_HOME="${sdkRoot}"
          export ANDROID_SDK_ROOT="${sdkRoot}"
          export NDK_HOME="${sdkRoot}/ndk/${ndkVersion}"
          export ANDROID_NDK_HOME="$NDK_HOME"
          export ANDROID_NDK_ROOT="$NDK_HOME"
          export JAVA_HOME="${pkgs.jdk17.home}"
          # Force Gradle to use the Nix-provided aapt2 instead of downloading an
          # incompatible prebuilt (a common Nix + Android Gradle failure).
          export GRADLE_OPTS="-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdkRoot}/build-tools/37.0.0/aapt2"
          # Put adb / emulator / avdmanager on PATH (they live under the SDK dir).
          export PATH="${sdkRoot}/platform-tools:${sdkRoot}/emulator:${sdkRoot}/cmdline-tools/latest/bin:$PATH"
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
            echo "an emulator is already running — reuse it (emu-view / ./gradlew installDebug):"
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
          ks="apps/android/release.keystore"
          props="apps/android/keystore.properties"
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

        # ── The self-hosted sync server (server/selfhost, its own Cargo workspace) ──
        # Built with a minimal toolchain from the same rust-overlay pin as the devshell, so a host
        # such as an aarch64 home server builds it without the Android targets. Tests run in
        # scripts/check.sh, not here, which keeps the build on a small server short.
        rustMinimal = pkgs.rust-bin.stable.latest.minimal;
        rustPlatformMinimal = pkgs.makeRustPlatform { cargo = rustMinimal; rustc = rustMinimal; };
        akonSync = rustPlatformMinimal.buildRustPackage {
          pname = "akon-sync";
          version = "0.1.0";
          src = pkgs.lib.fileset.toSource {
            root = ./.;
            # The root Cargo.toml: crates/sync and crates/sync-server inherit its workspace
            # dependencies and lints.
            fileset = pkgs.lib.fileset.unions [
              ./Cargo.toml
              ./crates/sync
              ./crates/sync-server
              ./crates/store
              ./crates/receipt
              ./crates/zone
              ./server/selfhost
            ];
          };
          cargoRoot = "server/selfhost";
          buildAndTestSubdir = "server/selfhost";
          cargoLock.lockFile = ./server/selfhost/Cargo.lock;
          doCheck = false;
          meta = {
            description = "Self-hosted Akon Money sync server (akon-sync serve) and its admin tools";
            mainProgram = "akon-sync";
            platforms = pkgs.lib.platforms.linux;
          };
        };

        # The runbook's first deploy in a VM (x86_64 with KVM; run by hand, not in check.sh):
        # nix build .#checks.x86_64-linux.akon-sync-vm (server/selfhost/README.md).
        akonSyncVm = pkgs.testers.runNixOSTest {
          name = "akon-sync-first-deploy";
          nodes.machine = { pkgs, ... }: {
            imports = [ self.nixosModules.akon-sync ];
            services.akon-sync.enable = true;
            services.akon-sync.package = akonSync;
            environment.systemPackages = [ pkgs.curl ];
          };
          testScript = builtins.readFile ./server/selfhost/vm-test.py;
        };

      in
      {
        packages.akon-sync = akonSync;
        checks = pkgs.lib.optionalAttrs (system == "x86_64-linux") { akon-sync-vm = akonSyncVm; };

        devShells.default = pkgs.mkShell {
          packages = [
            rustToolchain
            androidSdk

            pkgs.jdk17

            pkgs.cargo-nextest
            pkgs.cargo-ndk
            pkgs.util-linux
            pkgs.cargo-deny

            pkgs.wrangler
            pkgs.binaryen
            pkgs.esbuild
            wasmBindgenCli
            workerBuild

            avd-create
            emu-start
            emu-view
            pkgs.scrcpy

            android-keygen
          ];

          shellHook = ''
            ${androidEnv androidSdkRoot}
            export WASM_BINDGEN_BIN="${wasmBindgenCli}/bin/wasm-bindgen"
            export WASM_OPT_BIN="${pkgs.binaryen}/bin/wasm-opt"
            export ESBUILD_BIN="${pkgs.esbuild}/bin/esbuild"

            echo "akon-money devshell ready"
            echo "  rust    $(rustc --version 2>/dev/null | cut -d' ' -f2)   java $(java -version 2>&1 | head -1 | cut -d'"' -f2)"
            echo "  android : ANDROID_HOME + NDK_HOME set"
            echo "  emulator: avd-create · emu-start (headless) · emu-view (scrcpy window)"
            echo "  app     : cd apps/android && ./gradlew verify"
            echo "  worker  : worker-build · wasm-bindgen · wasm-opt · esbuild · wrangler (wasm32-unknown-unknown)"
            echo "  release : scripts/release-android.sh (android-keygen only for a brand-new key)"
            if [ ! -w /dev/kvm ]; then
              echo "  ⚠ /dev/kvm not writable — emulator will be slow or fail."
              echo "    add yourself to the 'kvm' group (or fix its perms) and re-log."
            fi
          '';
        };

        devShells.release = pkgs.mkShell {
          packages = [
            rustToolchain
            releaseSdk
            pkgs.jdk17
            pkgs.cargo-ndk
            pkgs.util-linux
            pkgs.cargo-deny
          ];
          shellHook = androidEnv releaseSdkRoot;
        };

        devShells.sign = pkgs.mkShell {
          packages = [
            signSdk
            pkgs.jdk17
          ];
          shellHook = androidEnv signSdkRoot;
        };

        # Lean shell for Rust-only checks (cargo test / clippy); no Android SDK.
        devShells.ci = pkgs.mkShell {
          packages = [
            rustToolchain
          ];
        };
      });
}
