# Docs

| Doc | What it holds |
|---|---|
| [architecture.md](architecture.md) | Module and pipeline map (stage → code → what it does) and the main data flows |
| [adr/README.md](adr/README.md) | Architecture decision records and the map from planning IDs (D-xx, A-xx) to them |
| [facts.md](facts.md) | Confirmed facts about Frankfurter, Android SAF, SQLite and the platform, with sources |
| [verification.md](verification.md) | Manual checklist: one check per user-facing behavior on a device or emulator |
| [rollback.md](rollback.md) | How to go back to the previous release without losing data |
| [sync-protocol.md](sync-protocol.md) | Planned sync protocol (draft v1, ADR 0029): ops, merge, snapshots, keys, endpoints, passphrase policy and test plan |
| [sync-app-state.md](sync-app-state.md) | Every `app_state` key, whether it syncs, and the keys flagged as maybe device-only |
| [threat-model.md](threat-model.md) | Threat model for the planned sync (ADR 0029): assets, actors, STRIDE per component, mitigations by phase |
| [engineering-guidelines.md](engineering-guidelines.md) | The owner's stack-agnostic engineering rules (`AGENTS.md` wins where they differ) |

Commands, layout and hard constraints live in [`AGENTS.md`](../AGENTS.md); `scripts/check.sh` runs
every gate that needs no emulator (the connected tests and `crates/ffi/jvm-smoke/run.sh` run
separately).
