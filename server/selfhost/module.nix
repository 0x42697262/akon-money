# The NixOS module of the self-hosted sync server (ADR 0031, server/selfhost/README.md).
# `flake.nix` exports it as `nixosModules.akon-sync`; `self` is the akon-money flake.
#
# Every setting is an option. The numeric limits default to null, which leaves the binary's own
# default (the named constants of crates/sync-server and server/selfhost/src/constants.rs);
# tests/module.rs keeps the registration modes and the shared defaults in step with the binary.
self:
{ config, lib, pkgs, ... }:

let
  cfg = config.services.akon-sync;
  inherit (lib) mkEnableOption mkIf optional optionals types;

  stateDirectory = "akon-sync";

  # Options passed only when set, so the binary's defaults stay the single source.
  optionalFlag = flag: value: optionals (value != null) [ flag (toString value) ];

  serveArgs = [
    "serve"
    "--data-dir" cfg.dataDir
    "--listen" cfg.listenAddress
    "--port" (toString cfg.port)
    "--registration" cfg.registration
  ]
  ++ optionalFlag "--account-quota-bytes" cfg.limits.accountQuotaBytes
  ++ optionalFlag "--max-ops-per-day" cfg.limits.maxOpsPerDay
  ++ optionalFlag "--max-devices" cfg.limits.maxDevices
  ++ optionalFlag "--max-snapshot-bytes" cfg.limits.maxSnapshotBytes
  ++ optionalFlag "--max-concurrent-requests" cfg.maxConcurrentRequests
  ++ optionalFlag "--request-timeout-s" cfg.requestTimeoutSeconds
  ++ [ "--max-connections" (toString cfg.maxConnections) ]
  ++ optionalFlag "--header-timeout-s" cfg.headerTimeoutSeconds
  ++ optionalFlag "--write-timeout-s" cfg.writeTimeoutSeconds
  ++ optionalFlag "--connection-lifetime-s" cfg.connectionLifetimeSeconds;

  # File descriptors beyond the open connections: the database, its write-ahead log, the lock,
  # the listener, the journal and the runtime.
  extraOpenFiles = 64;

  # `akon-sync-invite`: mints an invite as the service user with the configured expiry. Run as
  # root it switches to that user first, so the database it may create is the service's; run as
  # anyone else it refuses.
  inviteCommand = pkgs.writeShellScriptBin "akon-sync-invite" ''
    set -eu
    invite=(${lib.getExe cfg.package} invite --data-dir ${lib.escapeShellArg cfg.dataDir} --days ${toString cfg.inviteDays} "$@")
    case "$(${pkgs.coreutils}/bin/id -un)" in
      root) exec ${pkgs.util-linux}/bin/runuser -u akon-sync -- "''${invite[@]}" ;;
      akon-sync) exec "''${invite[@]}" ;;
      *) echo "akon-sync-invite: run it as root (sudo) or as akon-sync" >&2; exit 1 ;;
    esac
  '';

  # `akon-sync` on the PATH: every admin command (account, backup, check, restore, …) runs as the
  # service user, so a file it creates in the data directory stays the service's. Run as root it
  # switches to that user; run as anyone else it refuses. The binary itself also refuses to run as
  # anyone but the data directory's owner.
  adminCommand = pkgs.writeShellScriptBin "akon-sync" ''
    set -eu
    case "$(${pkgs.coreutils}/bin/id -un)" in
      root) exec ${pkgs.util-linux}/bin/runuser -u akon-sync -- ${lib.getExe cfg.package} "$@" ;;
      akon-sync) exec ${lib.getExe cfg.package} "$@" ;;
      *) echo "akon-sync: run it as root (sudo) or as akon-sync" >&2; exit 1 ;;
    esac
  '';

  # The systemd hardening of both units. A directive the host cannot apply (a container may lack
  # a kernel feature) is dropped by naming it in `disabledHardening`; the README lists what was
  # checked on the target host.
  hardening = {
    NoNewPrivileges = true;
    CapabilityBoundingSet = "";
    AmbientCapabilities = "";
    ProtectSystem = "strict";
    ProtectHome = true;
    PrivateTmp = true;
    PrivateDevices = true;
    ProtectKernelTunables = true;
    ProtectKernelModules = true;
    ProtectKernelLogs = true;
    ProtectControlGroups = true;
    ProtectClock = true;
    ProtectHostname = true;
    ProtectProc = "invisible";
    ProcSubset = "pid";
    RestrictNamespaces = true;
    RestrictRealtime = true;
    RestrictSUIDSGID = true;
    RemoveIPC = true;
    LockPersonality = true;
    MemoryDenyWriteExecute = true;
    SystemCallArchitectures = "native";
    SystemCallFilter = [ "@system-service" "~@privileged" "~@resources" ];
    SystemCallErrorNumber = "EPERM";
    UMask = "0077";
  };
  harden = settings: lib.filterAttrs (name: _: !(lib.elem name cfg.disabledHardening)) (hardening // settings);

  ownData = cfg.dataDir == "/var/lib/${stateDirectory}";
in
{
  options.services.akon-sync = {
    enable = mkEnableOption "the self-hosted Akon Money sync server (akon-sync serve)";

    package = lib.mkOption {
      type = types.package;
      default = self.packages.${pkgs.stdenv.hostPlatform.system}.akon-sync;
      defaultText = lib.literalExpression "akon-money.packages.\${system}.akon-sync";
      description = "The akon-sync package.";
    };

    listenAddress = lib.mkOption {
      # An IP literal, as the binary's --listen takes (a host name such as "localhost" is refused).
      type = types.strMatching "[0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+|[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*";
      default = "127.0.0.1";
      description = ''
        The address to listen on. Keep it on the loopback behind a tunnel or reverse proxy:
        `cf-connecting-ip` is trusted only from a loopback peer, and IPAddressAllow follows
        `allowedAddresses`.
      '';
    };

    port = lib.mkOption {
      type = types.port;
      default = 8790;
      description = "The port to listen on.";
    };

    dataDir = lib.mkOption {
      type = types.path;
      default = "/var/lib/akon-sync";
      description = ''
        The database, the OPAQUE server setup and the lock file (0700, owned by the service user).
        The default is systemd's StateDirectory; another path must already exist with that owner.
      '';
    };

    registration = lib.mkOption {
      type = types.enum [ "invite" "first-account" "closed" ];
      default = "invite";
      description = ''
        Who may create an account: `invite` (a one-time code from `akon-sync-invite`),
        `first-account` (the first sign-up only) or `closed` (nobody). There is no open mode.
      '';
    };

    inviteDays = lib.mkOption {
      type = types.ints.between 1 30;
      default = 7;
      description = "Days an invite minted with `akon-sync-invite` stays valid.";
    };

    backupDir = lib.mkOption {
      type = types.nullOr types.path;
      default = "/var/backup/akon-sync";
      description = ''
        Where the backup timer writes a consistent copy of the database (created 0700 for the
        service user); null turns the timer off. Keep it out of any tree a file server shares or
        another user owns (such a user could rename or delete the backups); another disk than
        `dataDir` is better still, when it has the same protection.
      '';
    };

    backupKeep = lib.mkOption {
      type = types.ints.between 1 3650;
      default = 14;
      description = "How many backups to keep in `backupDir`, newest first.";
    };

    backupCalendar = lib.mkOption {
      type = types.str;
      default = "daily";
      description = "When the backup timer runs (systemd OnCalendar).";
    };

    limits = {
      accountQuotaBytes = lib.mkOption {
        type = types.nullOr types.ints.positive;
        default = null;
        description = "Bytes one account may store; null keeps the protocol default (256 MiB).";
      };
      maxOpsPerDay = lib.mkOption {
        type = types.nullOr types.ints.positive;
        default = null;
        description = "Ops one account may push per UTC day; null keeps the protocol default.";
      };
      maxDevices = lib.mkOption {
        type = types.nullOr types.ints.positive;
        default = null;
        description = "Devices per account; null keeps the protocol default.";
      };
      maxSnapshotBytes = lib.mkOption {
        type = types.nullOr types.ints.positive;
        default = null;
        description = "Encrypted bytes of one snapshot; null keeps the protocol default.";
      };
    };

    maxConcurrentRequests = lib.mkOption {
      type = types.nullOr types.ints.positive;
      default = null;
      description = "Requests answered at once (more get 503); null keeps the binary's default.";
    };

    requestTimeoutSeconds = lib.mkOption {
      type = types.nullOr types.ints.positive;
      default = null;
      description = "Seconds a request may take, its body included; null keeps the binary's default.";
    };

    maxConnections = lib.mkOption {
      type = types.ints.positive;
      default = 256;
      description = ''
        Connections open at once (more wait in the listen queue); LimitNOFILE follows it. Each one
        holds at most 64 KiB of an unfinished request head.
      '';
    };

    headerTimeoutSeconds = lib.mkOption {
      type = types.nullOr types.ints.positive;
      default = null;
      description = ''
        Seconds a connection may take to send a request's head, also the idle time of a kept-alive
        connection; null keeps the binary's default.
      '';
    };

    writeTimeoutSeconds = lib.mkOption {
      type = types.nullOr types.ints.positive;
      default = null;
      description = ''
        Seconds a connection may stay unable to write (its client reads no answers) before it is
        closed; null keeps the binary's default.
      '';
    };

    connectionLifetimeSeconds = lib.mkOption {
      type = types.nullOr types.ints.positive;
      default = null;
      description = ''
        Seconds a connection may stay open before it finishes its request and closes; null keeps
        the binary's default.
      '';
    };

    allowedAddresses = lib.mkOption {
      type = types.listOf types.str;
      default = [ "localhost" ];
      description = "systemd IPAddressAllow of the server; everything else is denied.";
    };

    memoryMax = lib.mkOption {
      type = types.str;
      default = "512M";
      description = "systemd MemoryMax of the server.";
    };

    tasksMax = lib.mkOption {
      type = types.ints.positive;
      default = 64;
      description = "systemd TasksMax of the server.";
    };

    disabledHardening = lib.mkOption {
      type = types.listOf types.str;
      default = [ ];
      example = [ "MemoryDenyWriteExecute" ];
      description = ''
        Hardening directives to leave out, for a host that cannot apply them (some containers).
        Name only directives the host was shown to refuse, and record why.
      '';
    };
  };

  config = mkIf cfg.enable {
    users.users.akon-sync = {
      isSystemUser = true;
      group = "akon-sync";
      home = cfg.dataDir;
    };
    users.groups.akon-sync = { };

    environment.systemPackages = [ adminCommand inviteCommand ];

    # The data directory exists from the first boot: the runbook's `setup` runs before the service
    # has ever started, so StateDirectory has not created it yet.
    # The lock files too, so whoever runs the first admin command, they are the service's.
    systemd.tmpfiles.rules =
      [ "d ${cfg.dataDir} 0700 akon-sync akon-sync -" ]
      ++ [
        "f ${cfg.dataDir}/akon-sync.lock 0600 akon-sync akon-sync -"
        "f ${cfg.dataDir}/akon-sync-tools.lock 0600 akon-sync akon-sync -"
      ]
      ++ optional (cfg.backupDir != null) "d ${cfg.backupDir} 0700 akon-sync akon-sync -";

    systemd.services.akon-sync = {
      description = "Akon Money sync server";
      wantedBy = [ "multi-user.target" ];
      after = [ "network.target" ];
      # Waits for `akon-sync setup` (the README's first step) instead of failing in a loop.
      unitConfig.ConditionPathExists = "${cfg.dataDir}/server-setup";
      serviceConfig = harden ({
        ExecStart = lib.escapeShellArgs ([ (lib.getExe cfg.package) ] ++ serveArgs);
        User = "akon-sync";
        Group = "akon-sync";
        Restart = "on-failure";
        RestartSec = 5;
        RestrictAddressFamilies = [ "AF_INET" "AF_INET6" "AF_UNIX" ];
        IPAddressAllow = cfg.allowedAddresses;
        IPAddressDeny = "any";
        # Counts the unit's traffic in BPF: `systemctl show akon-sync -p IPIngressBytes` shows a
        # number only where the BPF firewall above is in force (the README's deploy check).
        IPAccounting = true;
        MemoryMax = cfg.memoryMax;
        TasksMax = cfg.tasksMax;
        LimitNOFILE = cfg.maxConnections + extraOpenFiles;
        ReadWritePaths = [ cfg.dataDir ];
      } // lib.optionalAttrs ownData {
        StateDirectory = stateDirectory;
        StateDirectoryMode = "0700";
      });
    };

    systemd.services.akon-sync-backup = mkIf (cfg.backupDir != null) {
      description = "Akon Money sync server backup";
      after = [ "akon-sync.service" ];
      # A timer run before the first `setup` and start skips instead of failing.
      unitConfig.ConditionPathExists = "${cfg.dataDir}/sync.db";
      serviceConfig = harden {
        Type = "oneshot";
        ExecStart = lib.escapeShellArgs [
          (lib.getExe cfg.package) "backup" "--data-dir" cfg.dataDir cfg.backupDir "--keep" (toString cfg.backupKeep)
        ];
        User = "akon-sync";
        Group = "akon-sync";
        RestrictAddressFamilies = "none";
        IPAddressDeny = "any";
        ReadWritePaths = [ cfg.dataDir cfg.backupDir ];
      };
    };

    systemd.timers.akon-sync-backup = mkIf (cfg.backupDir != null) {
      wantedBy = [ "timers.target" ];
      timerConfig = {
        OnCalendar = cfg.backupCalendar;
        Persistent = true;
        RandomizedDelaySec = "15m";
      };
    };
  };
}
